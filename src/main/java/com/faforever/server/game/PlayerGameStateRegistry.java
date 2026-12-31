package com.faforever.server.game;

import com.faforever.server.game.PlayerGameState.Locked;
import com.faforever.server.game.PlayerGameState.Playing;
import com.faforever.server.game.PlayerGameState.StartId;
import com.faforever.server.game.PlayerGameState.Starting;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.event.GamePlayerEvent;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Slf4j
@ApplicationScoped
public class PlayerGameStateRegistry {

    private final InstantSource instantSource;
    private final GameRegistry gameRegistry;
    private final GameObjectRepository gameObjectRepository;
    private final Map<Integer, PlayerGameState> states = new ConcurrentHashMap<>();

    PlayerGameStateRegistry(InstantSource instantSource, GameRegistry gameRegistry,
                            GameObjectRepository gameObjectRepository, GameMetrics gameMetrics) {
        this.instantSource = instantSource;
        this.gameRegistry = gameRegistry;
        this.gameObjectRepository = gameObjectRepository;
        gameMetrics.registerPlayerGameStates(states);
    }

    @Nullable GameHandler getGame(int playerId) {
        if (!(states.get(playerId) instanceof Playing(int gameId))) {
            return null;
        }

        GameHandler gameHandler = gameRegistry.get(gameId);
        if (gameHandler == null) {
            removePlaying(playerId, gameId);
        }

        return gameHandler;
    }

    /// A lock the player already holds for the same game type is extended.
    boolean tryLock(int playerId, GameType.ServiceControlled gameType, Duration expiry) {
        releaseDisconnectedGame(playerId);
        return transition(playerId, new Locked(gameType, instantSource.instant().plus(expiry)),
                          free().or(lockedFor(gameType)));
    }

    void releaseLock(int playerId, GameType.ServiceControlled gameType) {
        removeIf(playerId, state -> state instanceof Locked locked && Objects.equals(locked.gameType(), gameType));
    }

    /// Accepts a free player or one locked for `gameType`, consuming the lock.
    boolean tryPrepareStart(int playerId, GameType gameType, StartId startId) {
        releaseDisconnectedGame(playerId);
        return transition(playerId, new Starting(startId), free().or(lockedFor(gameType)));
    }

    /// Clears the player's state if they are still launching for `launchId`. Any lock the player held before the
    /// launch is not restored, so a canceled launch consumes it. Does nothing for any other state, so it is safe to call
    /// after the player has moved on to [Playing].
    void cancelStart(int playerId, StartId startId) {
        removeIf(playerId, state -> state instanceof Starting(StartId id) && Objects.equals(id, startId));
    }

    /// Moves the player to [Playing] and launches them into the game. With a `startId` the player must be
    /// in the [Starting] state it owns; without one the player must be free. If the game rejects the player the
    /// playing state is removed; if the player is already part of the game it is kept, since they are still playing it.
    ///
    /// @return whether the player was launched
    boolean start(GameHandler gameHandler, PlayerLaunchDetails playerLaunchDetails,
                  PlayerGameState.@Nullable StartId startId) {
        int playerId = playerLaunchDetails.player().id();
        int gameId = gameHandler.getGameId();
        releaseDisconnectedGame(playerId);
        if (!transition(playerId, new Playing(gameId), startingFor(startId))) {
            LOG.warn("Player {} not able to launch for request {} from state {}, not launching into game {}", playerId,
                     startId, Objects.toString(states.get(playerId), "idle"), gameId);
            return false;
        }

        return switch (gameHandler.startPlayer(playerLaunchDetails)) {
            case STARTED -> true;
            case ALREADY_IN_GAME -> {
                LOG.warn("Player {} is already part of game {}, not launching again", playerId, gameId);
                yield false;
            }
            case REJECTED -> {
                removePlaying(playerId, gameId);
                yield false;
            }
        };
    }

    /// Puts a free player, or one already playing `gameId`, back into [Playing] `gameId`.
    boolean tryRestore(int playerId, int gameId) {
        return transition(playerId, new Playing(gameId),
                          free().or(playing(gameId)));
    }

    @SuppressWarnings("unused")
    void onPlayerLeftGame(@Observes GamePlayerEvent.Left event) {
        int playerId = event.playerId();
        int gameId = event.gameId();
        removePlaying(playerId, gameId);
    }

    private void removePlaying(int playerId, int gameId) {
        states.remove(playerId, new Playing(gameId));
    }

    /// A disconnected player who starts something else has left their game: one still in it restores their session.
    private void releaseDisconnectedGame(int playerId) {
        if (!(states.get(playerId) instanceof Playing(int gameId))) {
            return;
        }

        GameHandler gameHandler = gameRegistry.get(gameId);
        if (gameHandler != null && gameHandler.releaseDisconnectedPlayer(playerId)) {
            removePlaying(playerId, gameId);
        }
    }

    /// Lets the game the player is playing know their session is still open, which reconnects them after the session
    /// expired here or the service restarted.
    void onSessionExisting(@Observes PlayerSessionLifecycleEvent.Existing event) {
        GameHandler gameHandler = getGame(event.playerId());
        if (gameHandler != null) {
            gameHandler.refreshPlayerSession(event.playerId(), event.sessionId());
        }
    }

    /// Marks the player disconnected from the game they are playing. Their playing state is kept until they leave the
    /// game, so a returning session can reconnect them.
    void onSessionGone(@Observes PlayerSessionLifecycleEvent.Gone event) {
        gameObjectRepository.evictPlayerFromCache(event.playerId());

        if (!(states.get(event.playerId()) instanceof Playing(int gameId))) {
            LOG.debug("Disconnected player not in game");
            return;
        }

        GameHandler gameHandler = gameRegistry.get(gameId);
        if (gameHandler == null) {
            LOG.warn("Game {} of disconnected player {} no longer exists", gameId, event.playerId());
            return;
        }

        gameHandler.removePlayerSession(event.sessionId(), event.playerId());
    }

    @Scheduled(every = "1m", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void cleanUpExpiredStates() {
        removeExpiredLocks();
        removePlayingNonExistentGames();
    }

    private void removeExpiredLocks() {
        Instant now = instantSource.instant();
        removeAllMatching(state -> state instanceof Locked locked && !now.isBefore(locked.expirationTime()),
                          "expired locks");
    }

    private void removePlayingNonExistentGames() {
        removeAllMatching(state -> state instanceof Playing(int gameId) && !gameRegistry.contains(gameId),
                          "playing states of non existent games");
    }

    Map<Integer, String> describeStates(Collection<Integer> playerIds) {
        return playerIds.stream()
                        .collect(Collectors.toMap(Function.identity(),
                                                  playerId -> Objects.toString(states.get(playerId), "idle")));
    }

    Map<Integer, PlayerGameState> getStates() {
        return Map.copyOf(states);
    }

    /// Atomically moves the player to `next` if their current state, which is null for a player with no state,
    /// matches `allowedFrom`.
    ///
    /// @return whether the player moved to `next`
    private boolean transition(int playerId, PlayerGameState next, Predicate<@Nullable PlayerGameState> allowedFrom) {
        return states.compute(playerId, (_, current) -> allowedFrom.test(current) ? next : current) == next;
    }

    /// Matches a player with no state or an expired lock. The predicate is also given null for a player with no state.
    private Predicate<@Nullable PlayerGameState> free() {
        Instant now = instantSource.instant();
        return state -> state == null || state instanceof Locked locked && locked.isExpired(now);
    }

    private Predicate<@Nullable PlayerGameState> lockedFor(GameType gameType) {
        return state -> state instanceof Locked locked && Objects.equals(locked.gameType(), gameType);
    }

    private Predicate<@Nullable PlayerGameState> startingFor(PlayerGameState.@Nullable StartId startId) {
        return startId == null ? free() : new Starting(startId)::equals;
    }

    private Predicate<@Nullable PlayerGameState> playing(int gameId) {
        return state -> state instanceof Playing(int playingGameId) && playingGameId == gameId;
    }

    private void removeIf(int playerId, Predicate<PlayerGameState> predicate) {
        states.computeIfPresent(playerId, (_, current) -> predicate.test(current) ? null : current);
    }

    private void removeAllMatching(Predicate<PlayerGameState> predicate, String description) {
        int removed = 0;
        for (Map.Entry<Integer, PlayerGameState> entry : Set.copyOf(states.entrySet())) {
            // conditional remove so a state changed since it was tested is kept
            if (predicate.test(entry.getValue()) && states.remove(entry.getKey(), entry.getValue())) {
                removed++;
            }
        }

        if (removed == 0) {
            LOG.debug("No {} to remove", description);
        } else {
            LOG.info("Removed {} {}", removed, description);
        }
    }
}
