package com.faforever.server.game;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.RatingRange;
import com.faforever.server.game.dto.Visibility;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.message.service.PlayerLockRequest;
import com.faforever.server.message.service.PlayerLockResponse;
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.message.service.ServiceGameResponse;
import com.faforever.server.player.GameInfoWithFilter;
import io.micrometer.core.annotation.Counted;
import io.micrometer.core.annotation.Timed;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import io.smallrye.reactive.messaging.rabbitmq.IncomingRabbitMQMetadata;
import io.smallrye.reactive.messaging.rabbitmq.OutgoingRabbitMQMetadata;
import jakarta.annotation.Nullable;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Outgoing;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@ApplicationScoped
@RunOnVirtualThread
public class GameTracker {

    private final Emitter<OutboundGameMessage<GameMessage.Server>> outboundEmitter;

    private final GameTrackerRepository gameTrackerRepository;
    private final GameDetailsRepository gameDetailsRepository;

    private final Instance<GameHandler> gameHandlerInstance;

    private final InstantSource instantSource;

    private final MultiGauge gameMultiGauge;

    private final Map<Integer, PlayerGameState> playerGameStateMap = new ConcurrentHashMap<>();
    private final Map<Integer, GameHandler> gameIdMap = new ConcurrentHashMap<>();
    private final AtomicInteger gameCounter = new AtomicInteger();

    GameTracker(@Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> outboundEmitter,
                GameTrackerRepository gameTrackerRepository, GameDetailsRepository gameDetailsRepository,
                Instance<GameHandler> gameHandlerInstance, InstantSource instantSource, MeterRegistry meterRegistry) {
        this.outboundEmitter = outboundEmitter;
        this.gameTrackerRepository = gameTrackerRepository;
        this.gameDetailsRepository = gameDetailsRepository;
        this.gameHandlerInstance = gameHandlerInstance;
        this.instantSource = instantSource;
        this.gameMultiGauge = MultiGauge.builder("faf.games.active").register(meterRegistry);
        meterRegistry.gauge("faf.player.game", playerGameStateMap, stateMap -> stateMap.values()
                                                                                       .stream()
                                                                                       .filter(playerGameState -> playerGameState instanceof PlayerGameState.Playing)
                                                                                       .count());
    }

    @PostConstruct
    void initialize() {
        gameCounter.set(gameTrackerRepository.findMaxGameId().orElse(1));
    }

    @Scheduled(every = "15s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void updateGameMultiGauge() {
        List<MultiGauge.Row<Number>> rows = gameIdMap.values()
                                                     .stream()
                                                     .map(gameHandler -> new GameGaugeTags(gameHandler.getState(),
                                                                                           gameHandler.getDetails()
                                                                                                      .featuredMod()
                                                                                                      .technicalName(),
                                                                                           gameHandler.getDetails()
                                                                                                      .leaderboard()
                                                                                                      .technicalName()))
                                                     .collect(Collectors.groupingBy(Function.identity(), HashMap::new,
                                                                                    Collectors.counting()))
                                                     .entrySet()
                                                     .stream()
                                                     .map(entry -> {
                                                         GameGaugeTags gaugeTags = entry.getKey();
                                                         return MultiGauge.Row.of(
                                                                 Tags.of("featuredMod", gaugeTags.featuredMod(),
                                                                         "state", gaugeTags.state().name(),
                                                                         "leaderboard", gaugeTags.leaderboard()),
                                                                 entry.getValue());
                                                     })
                                                     .toList();
        gameMultiGauge.register(rows, true);
    }

    @Scheduled(every = "1s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void removeExpiredPlayerLocks() {
        Instant evaluationTime = instantSource.instant();

        Map<Integer, PlayerGameState.Locked> expiredLocks = playerGameStateMap.entrySet()
                                                                              .stream()
                                                                              .map(stateEntry -> stateEntry.getValue() instanceof PlayerGameState.Locked locked &&
                                                                                                 evaluationTime.isAfter(
                                                                                                         locked.expirationTime()) ?
                                                                                                 Map.entry(
                                                                                                         stateEntry.getKey(),
                                                                                                         locked) :
                                                                                                 null)
                                                                              .filter(Objects::nonNull)
                                                                              .collect(Collectors.toMap(
                                                                                      Map.Entry::getKey,
                                                                                      Map.Entry::getValue));

        if (expiredLocks.isEmpty()) {
            LOG.debug("No expired locks found");
            return;
        }

        LOG.info("Removing {} expired locks", expiredLocks.size());
        expiredLocks.forEach(playerGameStateMap::remove);
    }

    @Incoming("player-lock-request")
    @Outgoing("player-lock-response")
    @Timed(value = "faf.player.lock.handle", histogram = true)
    Message<PlayerLockResponse> handlePlayerLockRequest(Message<PlayerLockRequest> message) {
        PlayerLockRequest request = message.getPayload();

        final int playerId = request.playerId();
        final GameType.ServiceControlled gameType = request.gameType();
        PlayerLockResponse.State state = switch (request.action()) {
            case PlayerLockRequest.Action.Acquire(Duration secondsToExpiry) ->
                    tryLockForGameType(playerId, gameType, secondsToExpiry) ?
                    new PlayerLockResponse.State.Accepted() :
                    new PlayerLockResponse.State.Rejected();
            case PlayerLockRequest.Action.Release() -> {
                releaseLock(playerId, gameType);
                yield new PlayerLockResponse.State.Accepted();
            }
        };

        String fallbackRoutingKey = switch (state) {
            case PlayerLockResponse.State.Accepted _ -> "player.lock.accepted";
            case PlayerLockResponse.State.Rejected _ -> "player.lock.rejected";
        };

        return message.withPayload(new PlayerLockResponse(request.requestId(), state))
                      .addMetadata(createOutgoingMetadata(message, fallbackRoutingKey));
    }

    private boolean tryLockForGameType(int playerId, GameType.ServiceControlled gameType, Duration expiry) {
        return playerGameStateMap.compute(playerId, (_, existingGameState) -> switch (existingGameState) {
            case null -> createLock(gameType, expiry);
            case PlayerGameState.Locked(GameType.ServiceControlled type, _) when Objects.equals(type, gameType) ->
                    createLock(gameType, expiry);
            default -> existingGameState;
        }) instanceof PlayerGameState.Locked(
                GameType.ServiceControlled reservedGameType, _
        ) && Objects.equals(reservedGameType, gameType);
    }

    private PlayerGameState.Locked createLock(GameType.ServiceControlled gameType, Duration expiry) {
        return new PlayerGameState.Locked(gameType, instantSource.instant().plus(expiry));
    }

    private void releaseLock(int playerId, GameType.ServiceControlled gameType) {
        playerGameStateMap.computeIfPresent(playerId, (_, currentState) -> {
            if (currentState instanceof PlayerGameState.Locked(GameType.ServiceControlled type, _) &&
                Objects.equals(type, gameType)) {
                return null;
            } else {
                return currentState;
            }
        });
    }

    /**
     * Launches a game requested by a service. Players' locks are consumed whether or not the launch succeeds: on any
     * rejection or failure the players' launching state is cleared rather than restored to the lock they held. See
     * {@link ServiceGameRequest} for the contract with the requesting service.
     */
    @Incoming("game-launch-request")
    @Outgoing("game-launch-response")
    @Timed(value = "faf.game.launch.handle", histogram = true)
    Message<ServiceGameResponse> handleServiceLaunchRequest(Message<ServiceGameRequest> message) {
        ServiceGameRequest request = message.getPayload();
        GameType.ServiceControlled gameType = request.gameType();

        Set<Integer> playerIds = request.playerLaunchParameters()
                                        .stream()
                                        .map(ServiceGameRequest.LaunchParameters::playerId)
                                        .collect(Collectors.toSet());
        LaunchId launchId = new LaunchId.Service(request.requestId());
        if (!playerIds.stream().allMatch(id -> canLaunchForGameType(id, gameType, launchId))) {
            playerIds.forEach(playerId -> releaseLock(playerId, gameType));
            return rejectServiceLaunch(message);
        }

        Leaderboard leaderboard = gameDetailsRepository.loadLeaderboard(request.leaderboardId());
        if (leaderboard == null) {
            return rejectServiceLaunch(message);
        }
        FeaturedMod featuredMod = gameDetailsRepository.loadFeaturedMod(request.featuredModId());
        if (featuredMod == null) {
            return rejectServiceLaunch(message);
        }

        GameLaunchDetails gameLaunchDetails = createGameLaunchDetails(request);
        if (gameLaunchDetails == null) {
            return rejectServiceLaunch(message);
        }

        GameHandler gameHandler = createNewGame(request.gameTitle(), request.mapName(),
                                                new GameDetails(new Visibility.Public(Set.of()), null, leaderboard,
                                                                gameType, featuredMod, gameLaunchDetails.host(),
                                                                new RatingRange(false, null, null)));


        return message.withPayload(new ServiceGameResponse(message.getPayload().requestId(),
                                                           new ServiceGameResponse.State.Accepted(
                                                                   gameHandler.getGameId()))).withAck(() -> {
            if (!gameLaunchDetails.launchDetails()
                                  .stream()
                                  .allMatch(
                                          playerLaunchDetails -> launch(gameHandler, playerLaunchDetails, launchId))) {
                playerIds.forEach(playerId -> {
                    cancelLaunch(playerId, launchId);
                    removeConnectionToGame(playerId, gameHandler);
                });
                gameHandler.closeGame();
            }

            return message.ack();
        }).withNack(throwable -> {
            playerIds.forEach(playerId -> cancelLaunch(playerId, launchId));
            gameHandler.closeGame();
            return message.nack(throwable);
        }).addMetadata(createOutgoingMetadata(message, "game.launch.accepted"));
    }

    private @Nullable GameLaunchDetails createGameLaunchDetails(ServiceGameRequest request) {
        Collection<ServiceGameRequest.LaunchParameters> launchParameters = request.playerLaunchParameters();
        Set<Integer> playerIds = launchParameters.stream()
                                                 .map(ServiceGameRequest.LaunchParameters::playerId)
                                                 .collect(Collectors.toSet());
        if (playerIds.size() != launchParameters.size()) {
            LOG.warn("Duplicate players found in launch parameters: {}", launchParameters);
            return null;
        }


        Map<Integer, GamePlayer> playerMap = gameDetailsRepository.loadPlayers(playerIds)
                                                                  .stream()
                                                                  .collect(Collectors.toMap(GamePlayer::id,
                                                                                            Function.identity()));
        if (!playerIds.stream().allMatch(playerMap::containsKey)) {
            LOG.warn("Unable to find all request players: Found {}, Wanted {}", playerMap.keySet(), playerIds);
            return null;
        }


        GamePlayer host = playerMap.get(request.hostId());
        if (host == null) {
            LOG.warn("Unable to find host player: Wanted {}", request.hostId());
            return null;
        }

        Map<Integer, PlayerLaunchDetails.Automatic> launchDetailsMap = launchParameters.stream()
                                                                                       .map(launchParameter -> {
                                                                                           GamePlayer player = playerMap.get(
                                                                                                   launchParameter.playerId());
                                                                                           if (player == null) {
                                                                                               return null;
                                                                                           }
                                                                                           return new PlayerLaunchDetails.Automatic(
                                                                                                   launchParameter.sessionId(),
                                                                                                   player,
                                                                                                   request.gameOptions(),
                                                                                                   launchParameter.mapPosition(),
                                                                                                   launchParameters.size(),
                                                                                                   launchParameter.team(),
                                                                                                   launchParameter.faction());
                                                                                       })
                                                                                       .filter(Objects::nonNull)
                                                                                       .collect(Collectors.toMap(
                                                                                               playerLaunchDetails -> playerLaunchDetails.player()
                                                                                                                                         .id(),
                                                                                               Function.identity()));

        if (!playerIds.stream().allMatch(launchDetailsMap::containsKey)) {
            LOG.warn("Unable to find launch details for all request players: Found {}, Wanted {}",
                     launchDetailsMap.keySet(), playerIds);
            return null;
        }

        return new GameLaunchDetails(host, launchDetailsMap.values());
    }

    private record GameLaunchDetails(
            GamePlayer host,
            Collection<PlayerLaunchDetails.Automatic> launchDetails
    ) {
        private GameLaunchDetails {
            launchDetails = Set.copyOf(launchDetails);
        }
    }

    private Message<ServiceGameResponse> rejectServiceLaunch(Message<ServiceGameRequest> message) {
        ServiceGameRequest request = message.getPayload();
        request.playerLaunchParameters()
               .stream()
               .map(ServiceGameRequest.LaunchParameters::playerId)
               .forEach(playerId -> cancelLaunch(playerId, new LaunchId.Service(request.requestId())));
        return message.withPayload(
                              new ServiceGameResponse(request.requestId(), new ServiceGameResponse.State.Rejected()))
                      .addMetadata(createOutgoingMetadata(message, "game.launch.rejected"));
    }

    private static @org.jspecify.annotations.Nullable OutgoingRabbitMQMetadata createOutgoingMetadata(
            Message<?> message, String fallbackRoutingKey) {
        String replyTo = message.getMetadata(IncomingRabbitMQMetadata.class)
                                .map(IncomingRabbitMQMetadata::getReplyTo)
                                .orElse(null);

        OutgoingRabbitMQMetadata.Builder builder = OutgoingRabbitMQMetadata.builder();
        if (replyTo != null) {
            builder.withRoutingKey(replyTo).withExchange("");
        } else {
            builder.withRoutingKey(fallbackRoutingKey);
        }
        return builder.build();
    }

    private boolean canLaunchForGameType(int playerId, @Nullable GameType gameType, LaunchId launchId) {
        return playerGameStateMap.compute(playerId, (_, existingGameState) -> switch (existingGameState) {
            case null -> new PlayerGameState.Launching(launchId);
            case PlayerGameState.Locked(GameType.ServiceControlled lockedGameType, _) when Objects.equals(
                    lockedGameType, gameType) -> new PlayerGameState.Launching(launchId);
            default -> existingGameState;
        }) instanceof PlayerGameState.Launching(
                LaunchId launchingRequestId
        ) && Objects.equals(launchId, launchingRequestId);
    }

    /**
     * Clears the player's state if they are still launching for {@code launchId}. Any lock the player held before the
     * launch is not restored, so a cancelled launch consumes it. Does nothing for any other state, so it is safe to call
     * after the player has moved on to {@link PlayerGameState.Playing}.
     */
    private void cancelLaunch(int playerId, LaunchId launchId) {
        playerGameStateMap.computeIfPresent(playerId, (_, currentState) -> {
            if (currentState instanceof PlayerGameState.Launching(
                    LaunchId launchingRequestId
            ) && Objects.equals(launchingRequestId, launchId)) {
                return null;
            } else {
                return currentState;
            }
        });
    }

    @Incoming("gpg-inbound")
    @Timed(value = "faf.gpg.messages.delegated", histogram = true)
    void handleGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        PlayerGameState playerGameState = playerGameStateMap.get(message.playerId());
        if (!(playerGameState instanceof PlayerGameState.Playing(GameHandler gameHandler))) {
            LOG.warn("Received message from player not in a game: {}", message);
            return;
        }

        gameHandler.accept(message);
    }

    public void onSessionGone(long sessionId, int playerId) {
        gameDetailsRepository.evictPlayerFromCache(playerId);
        PlayerGameState playerGameState = playerGameStateMap.remove(playerId);
        if (!(playerGameState instanceof PlayerGameState.Playing(GameHandler gameHandler))) {
            LOG.debug("Disconnected player not in game");
            return;
        }

        gameHandler.markPlayerDisconnected(sessionId, playerId);
    }

    public Collection<GameInfoWithFilter> getActiveGames() {
        return gameIdMap.values()
                        .stream()
                        .map(GameHandler::createGameInfo)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
    }

    @Counted(value = "faf.games.action", extraTags = {"type", "host"})
    void hostGame(long sessionId, String title, String mapName, GameDetails gameDetails, String requestId) {
        LaunchId launchId = new LaunchId.Host(requestId);
        if (!canLaunchForGameType(gameDetails.host().id(), null, launchId)) {
            return;
        }

        GameHandler gameHandler = createNewGame(title, mapName, gameDetails);

        if (!launch(gameHandler, new PlayerLaunchDetails.Manual(sessionId, gameDetails.host()), launchId)) {
            gameHandler.closeGame();
        }
    }

    /**
     * Moves the player from the {@link PlayerGameState.Launching} state owned by {@code launchId} to
     * {@link PlayerGameState.Playing} and launches them into the game. If the launch is unsuccessful the playing state is removed.
     *
     * @return whether the player was launched
     */
    private boolean launch(GameHandler gameHandler, PlayerLaunchDetails playerLaunchDetails, LaunchId launchId) {
        int playerId = playerLaunchDetails.player().id();
        PlayerGameState currentState = playerGameStateMap.get(playerId);
        PlayerGameState.Playing playingState = new PlayerGameState.Playing(gameHandler);
        if (!(currentState instanceof PlayerGameState.Launching launchingState) ||
            !Objects.equals(launchingState.launchId(), launchId) ||
            !playerGameStateMap.replace(playerId, launchingState, playingState)) {
            LOG.warn("Player {} no longer launching for request {}, not launching into game {}", playerId, launchId,
                     gameHandler.getGameId());
            return false;
        }

        if (!gameHandler.launch(playerLaunchDetails)) {
            playerGameStateMap.remove(playerId, playingState);
            return false;
        }

        return true;
    }

    private GameHandler createNewGame(String title, String mapName, GameDetails gameDetails) {
        int gameId = nextGameId();
        GameHandler gameHandler = gameHandlerInstance.get();
        gameHandler.initializeDetails(gameId, title, mapName, gameDetails);
        gameIdMap.put(gameId, gameHandler);
        return gameHandler;
    }

    @Counted(value = "faf.games.action", extraTags = {"type", "join"})
    void joinGame(long sessionId, GamePlayer player, int gameId, @Nullable String password, String requestId) {
        GameHandler gameHandler = gameIdMap.get(gameId);
        if (gameHandler == null) {
            outboundEmitter.send(OutboundGameMessage.forSession(sessionId,
                                                                new GameMessage.GameJoinFailed("host_left_game",
                                                                                               gameId)));
            return;
        }

        if (!gameHandler.isJoinable()) {
            outboundEmitter.send(OutboundGameMessage.forSession(sessionId,
                                                                new GameMessage.GameJoinFailed("game_not_ready",
                                                                                               gameId)));
            return;
        }

        if (!gameHandler.passwordMatches(password)) {
            outboundEmitter.send(
                    OutboundGameMessage.forSession(sessionId, new GameMessage.GameJoinFailed("bad_password", gameId)));
            return;
        }

        if (!gameHandler.isVisibleToPlayer(player)) {
            outboundEmitter.send(
                    OutboundGameMessage.forSession(sessionId, new GameMessage.GameJoinFailed("not_eligible", gameId)));
            return;
        }

        LaunchId launchId = new LaunchId.Join(requestId);
        if (!canLaunchForGameType(player.id(), null, launchId)) {
            outboundEmitter.send(OutboundGameMessage.forSession(sessionId,
                                                                new GameMessage.GameJoinFailed("player_not_ready",
                                                                                               gameId)));
            return;
        }

        if (!launch(gameHandler, new PlayerLaunchDetails.Manual(sessionId, player), launchId)) {
            outboundEmitter.send(OutboundGameMessage.forSession(sessionId,
                                                                new GameMessage.GameJoinFailed("player_not_ready",
                                                                                               gameId)));
        }
    }

    int nextGameId() {
        return gameCounter.incrementAndGet();
    }

    void removeConnectionToGame(int playerId, GameHandler gameHandler) {
        playerGameStateMap.remove(playerId, new PlayerGameState.Playing(gameHandler));
    }

    void removeGame(GameHandler gameHandler) {
        if (!gameIdMap.remove(gameHandler.getGameId(), gameHandler)) {
            LOG.warn("Game handler not associated with game id in game tracker");
            return;
        }

        gameHandlerInstance.destroy(gameHandler);
    }

    @Counted(value = "faf.games.action", extraTags = {"type", "restore"})
    void restoreConnectionToGame(long sessionId, int playerId, int gameId) {
        GameHandler gameHandler = gameIdMap.get(gameId);
        if (gameHandler == null) {
            LOG.warn("Trying to restore connection to game that no longer exists");
            return;
        }

        PlayerGameState playerGameState = playerGameStateMap.get(playerId);
        switch (playerGameState) {
            case PlayerGameState.Playing(GameHandler playerGameHandler) -> {
                if (playerGameHandler != gameHandler) {
                    LOG.warn("Trying to restore connection to game that the player is not part of");
                    return;
                }
            }
            case PlayerGameState.Locked(GameType.ServiceControlled gameType, _) ->
                    LOG.warn("Trying to restore connection for player {} while reserved for game of type {}", playerId,
                             gameType);
            case PlayerGameState.Launching(LaunchId launchId) ->
                    LOG.warn("Trying to restore connection for player {} while launching game with request id {}",
                             playerId, launchId);
            case null -> {}
        }

        if (gameHandler.updatePlayerSession(playerId, sessionId)) {
            playerGameStateMap.put(playerId, new PlayerGameState.Playing(gameHandler));
        }
    }

    Map<Integer, PlayerGameState> getPlayerGameStateMap() {
        return Map.copyOf(playerGameStateMap);
    }

    sealed interface LaunchId {
        record Host(String requestId) implements LaunchId {}

        record Join(String requestId) implements LaunchId {}

        record Service(String requestId) implements LaunchId {}
    }

    sealed interface PlayerGameState {

        record Playing(GameHandler gameHandler) implements PlayerGameState {}

        record Launching(
                LaunchId launchId
        ) implements PlayerGameState {}

        record Locked(
                GameType.ServiceControlled gameType,
                Instant expirationTime
        ) implements PlayerGameState {}
    }

    private record GameGaugeTags(
            GameHandler.State state,
            String featuredMod,
            String leaderboard
    ) {}
}
