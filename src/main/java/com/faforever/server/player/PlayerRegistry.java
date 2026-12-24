package com.faforever.server.player;

import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.event.GameUpdateEvent;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.interceptor.cdi.MDCPopulated;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.message.service.PlayerSessionState;
import com.faforever.server.message.service.RatingUpdate;
import com.faforever.server.micrometer.PlayerSessionStateResolver;
import com.faforever.server.player.dto.LeaderboardRating;
import com.faforever.server.player.event.PlayerEvent;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import io.micrometer.core.annotation.Timed;
import io.micrometer.core.aop.MeterTag;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import io.smallrye.reactive.messaging.annotations.Blocking;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.slf4j.MDC;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@ApplicationScoped
class PlayerRegistry {

    private final Event<PlayerEvent> playerEvent;
    private final Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter;
    private final Emitter<Map<String, String>> playerConnectionsRequestEmitter;

    private final InstantSource instantSource;

    private final PlayerRegistryRepository playerRegistryRepository;

    @Getter(AccessLevel.PACKAGE)
    private final Map<Integer, Player> playerIdMap = new ConcurrentHashMap<>();
    @Getter(AccessLevel.PACKAGE)
    private final Map<Long, SessionDetails> sessionMap = new ConcurrentHashMap<>();
    @Getter(AccessLevel.PACKAGE)
    private final Map<Integer, GameInfoWithFilter> dirtyGames = new ConcurrentHashMap<>();

    PlayerRegistry(Event<PlayerEvent> playerEvent,
                   @Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter,
                   @Channel("player-session-request") Emitter<Map<String, String>> playerConnectionsRequestEmitter,
                   InstantSource instantSource, PlayerRegistryRepository playerRegistryRepository,
                   PlayerMetrics playerMetrics) {
        this.playerEvent = playerEvent;
        this.outboundEmitter = outboundEmitter;
        this.playerConnectionsRequestEmitter = playerConnectionsRequestEmitter;
        this.instantSource = instantSource;
        this.playerRegistryRepository = playerRegistryRepository;
        playerMetrics.registerOnlinePlayers(playerIdMap);
        playerMetrics.registerSessions(sessionMap);
        playerMetrics.registerDirtyGames(dirtyGames);
    }

    @PostConstruct
    void registerExistingPlayers() {
        playerConnectionsRequestEmitter.send(Map.of());
    }

    @Incoming("player-session-state")
    @Timed(value = "faf.player.session.update", histogram = true)
    @MDCPopulated
    @RunOnVirtualThread
    void handlePlayerSessionStatus(@MeterTag(key = "state",
                                             resolver = PlayerSessionStateResolver.class) PlayerSessionState playerSessionStatus) {
        switch (playerSessionStatus.state()) {
            case PlayerSessionState.State.New(Duration secondsToExpiry) -> {
                Player player = registerPlayerSession(playerSessionStatus.sessionId(), playerSessionStatus.playerId(),
                                                      secondsToExpiry);
                playerEvent.fire(new PlayerSessionLifecycleEvent.New(player.getId(), playerSessionStatus.sessionId(),
                                                                     player.getLeaderboardRatings()));
                LOG.info("Registered new session");
            }

            case PlayerSessionState.State.Existing(Duration secondsToExpiry) -> {
                Player player = registerPlayerSession(playerSessionStatus.sessionId(), playerSessionStatus.playerId(),
                                                      secondsToExpiry);
                playerEvent.fire(new PlayerSessionLifecycleEvent.Existing(player.getId(),
                                                                          playerSessionStatus.sessionId()));
            }
            case PlayerSessionState.State.Gone() -> unregisterSession(playerSessionStatus.sessionId());
        }
    }

    private Player registerPlayerSession(long sessionId, int playerId, Duration secondsToExpiry) {
        LOG.trace("Registering session");
        SessionDetails sessionDetails = sessionMap.computeIfAbsent(sessionId, _ -> new SessionDetails(playerId,
                                                                                                      instantSource.instant()
                                                                                                                   .plus(secondsToExpiry)));
        if (sessionDetails.getPlayerId() != playerId) {
            throw new IllegalStateException(
                    "Session already has an existing player of id %d".formatted(sessionDetails.getPlayerId()));
        }
        sessionDetails.setExpirationTime(instantSource.instant().plus(secondsToExpiry));

        return playerIdMap.compute(playerId, (id, player) -> {
            if (player == null) {
                player = initializePlayer(id);
            }
            player.addSession(sessionId);
            return player;
        });
    }

    private Player initializePlayer(int playerId) {
        Player player = playerRegistryRepository.loadPlayer(playerId)
                                                .orElseThrow(() -> new IllegalStateException(
                                                       "No user with id %d".formatted(playerId)));

        Collection<LeaderboardRating> leaderboardRatings = playerRegistryRepository.loadPlayerRatings(playerId);

        player.updateLeaderboardRatings(leaderboardRatings);
        return player;
    }

    private void unregisterSession(long sessionId) {
        LOG.info("Removing session");
        SessionDetails sessionDetails = sessionMap.remove(sessionId);
        if (sessionDetails == null) {
            LOG.warn("No player associated with session");
            return;
        }

        playerEvent.fire(new PlayerSessionLifecycleEvent.Gone(sessionDetails.getPlayerId(), sessionId));
        playerIdMap.computeIfPresent(sessionDetails.getPlayerId(), (_, player) -> {
            player.removeSession(sessionId);
            return player.hasAnySession() ? player : null;
        });


    }

    @Scheduled(every = "1m", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Timed(value = "faf.player.session.remove", histogram = true)
    @RunOnVirtualThread
    void removeExpiredSessions() {
        Instant evaluationTime = instantSource.instant();

        Set<Long> expiredSessionIds = sessionMap.entrySet()
                                                .stream()
                                                .filter(entry -> evaluationTime.isAfter(
                                                        entry.getValue().getExpirationTime()))
                                                .map(Map.Entry::getKey)
                                                .collect(Collectors.toSet());
        if (expiredSessionIds.isEmpty()) {
            LOG.debug("No expired sessions found");
            return;
        }

        LOG.info("Removing {} expired sessions", expiredSessionIds.size());
        expiredSessionIds.forEach(expiredSessionId -> {
            MDC.put(MDCInterceptor.SESSION_ID, String.valueOf(expiredSessionId));
            SessionDetails sessionDetails = sessionMap.get(expiredSessionId);
            if (sessionDetails != null) {
                MDC.put(MDCInterceptor.PLAYER_ID, String.valueOf(sessionDetails.getPlayerId()));
            }

            unregisterSession(expiredSessionId);

            MDC.remove(MDCInterceptor.SESSION_ID);
            MDC.remove(MDCInterceptor.PLAYER_ID);
        });
    }

    // Blocking rather than on a virtual thread: the messages are handled one at a time in arrival order, so a player's
    // later rating isn't overwritten by an earlier one.
    @Incoming("rating-updates")
    @Timed(value = "faf.player.leaderboard.update", histogram = true)
    @MDCPopulated
    @Blocking
    void handleRatingUpdate(RatingUpdate ratingUpdate) {
        if (!playerIdMap.containsKey(ratingUpdate.playerId())) {
            return;
        }

        Leaderboard leaderboard = playerRegistryRepository.loadLeaderboard(ratingUpdate.leaderboardTechnicalName());
        if (leaderboard == null) {
            LOG.warn("Ignoring rating update for unknown leaderboard {}", ratingUpdate.leaderboardTechnicalName());
            return;
        }

        LOG.debug("Updating {} rating after game id {}", leaderboard.technicalName(), ratingUpdate.gameId());
        LeaderboardRating rating = new LeaderboardRating(leaderboard.id(), ratingUpdate.newRatingMean(),
                                                         ratingUpdate.newRatingDeviation());
        playerIdMap.computeIfPresent(ratingUpdate.playerId(), (_, player) -> {
            player.updateLeaderboardRatings(List.of(rating));
            return player;
        });
    }

    @Scheduled(every = "1s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Timed(value = "faf.player.game.update", histogram = true)
    @RunOnVirtualThread
    void sendDirtyGames() {
        Map<Integer, GameInfoWithFilter> frozenDirtyGames = Map.copyOf(dirtyGames);
        if (frozenDirtyGames.isEmpty()) {
            return;
        }

        Set<GameInfo> visibleToAll = new HashSet<>();
        Set<GameInfoWithFilter> visibleToSome = new HashSet<>();

        frozenDirtyGames.values().forEach(gameInfoWithFilter -> {
            if (gameInfoWithFilter.filter() == PlayerGameFilter.VISIBLE_TO_ALL) {
                visibleToAll.add(gameInfoWithFilter.gameInfo());
            } else if (gameInfoWithFilter.filter() != PlayerGameFilter.VISIBLE_TO_NONE) {
                visibleToSome.add(gameInfoWithFilter);
            }
        });

        if (!visibleToAll.isEmpty()) {
            outboundEmitter.send(OutboundGameMessage.forAll(new GameMessage.GameInfoList(visibleToAll)));
        }

        playerIdMap.values().forEach(player -> {
            Set<GameInfo> visibleGames = visibleToSome.stream()
                                                      .filter(game -> game.filter()
                                                                          .isVisible(player.getId(), player::getRating))
                                                      .map(GameInfoWithFilter::gameInfo)
                                                      .collect(Collectors.toSet());
            GameMessage.GameInfoList filteredGameInfoMessage = new GameMessage.GameInfoList(visibleGames);
            if (filteredGameInfoMessage.games().isEmpty()) {
                return;
            }

            outboundEmitter.send(OutboundGameMessage.forPlayer(player.getId(), filteredGameInfoMessage));
        });

        frozenDirtyGames.forEach(dirtyGames::remove);
    }

    void onGameUpdate(@Observes GameUpdateEvent gameUpdateEvent) {
        dirtyGames.put(gameUpdateEvent.gameId(),
                       new GameInfoWithFilter(gameUpdateEvent.gameInfo(), gameUpdateEvent.playerGameFilter()));
    }

    record GameInfoWithFilter(
            GameInfo gameInfo,
            PlayerGameFilter filter
    ) {}

    @AllArgsConstructor
    @Setter
    @Getter
    static class SessionDetails {
        private final int playerId;
        private Instant expirationTime;
    }
}
