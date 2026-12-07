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
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.message.service.ServiceGameResponse;
import com.faforever.server.player.GameInfoWithFilter;
import io.micrometer.core.annotation.Counted;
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
                                                     .map(gameHandler -> gameHandler.getDetails() == null ?
                                                                         null :
                                                                         new GameGaugeTags(gameHandler.getState(),
                                                                                           gameHandler.getDetails()
                                                                                                      .featuredMod()
                                                                                                      .technicalName(),
                                                                                           gameHandler.getDetails()
                                                                                                      .leaderboard()
                                                                                                      .technicalName()))
                                                     .filter(Objects::nonNull)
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

    @Incoming("game-launch-request")
    @Outgoing("game-launch-response")
    Message<ServiceGameResponse> handleServiceLaunchRequest(Message<ServiceGameRequest> message) {
        ServiceGameRequest request = message.getPayload();
        GameType.ServiceControlled gameType = request.gameType();

        Set<Integer> playerIds = request.playerLaunchParameters()
                                        .stream()
                                        .map(ServiceGameRequest.LaunchParameters::playerId)
                                        .collect(Collectors.toSet());
        if (!playerIds.stream().allMatch(playerId -> reserveForGameType(playerId, gameType, Duration.ofMinutes(1)))) {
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
        GameHandler gameHandler = createNewGame(request.gameTitle(), request.mapName(),
                                                new GameDetails(new Visibility.Public(Set.of()), null, leaderboard,
                                                                gameType, featuredMod, gameLaunchDetails.host(),
                                                                new RatingRange(false, null, null)));


        return message.withPayload(new ServiceGameResponse(message.getPayload().requestId(),
                                                           new ServiceGameResponse.State.Accepted(
                                                                   gameHandler.getGameId()))).withAck(() -> {
            gameLaunchDetails.launchDetails().forEach(playerLaunchDetails -> launch(gameHandler, playerLaunchDetails));
            return message.ack();
        }).addMetadata(createOutgoingMetadata(message, "response.game.launch.accepted"));
    }

    private GameLaunchDetails createGameLaunchDetails(ServiceGameRequest request) {
        Set<Integer> playerIds = request.playerLaunchParameters()
                                        .stream()
                                        .map(ServiceGameRequest.LaunchParameters::playerId)
                                        .collect(Collectors.toSet());

        Map<Integer, GamePlayer> playerMap = gameDetailsRepository.loadPlayers(playerIds)
                                                                  .stream()
                                                                  .collect(Collectors.toMap(GamePlayer::id,
                                                                                            Function.identity()));
        if (!playerIds.stream().allMatch(playerMap::containsKey)) {
            throw new IllegalStateException("Unable to find player");
        }


        GamePlayer host = playerMap.get(request.hostId());
        if (host == null) {
            throw new IllegalStateException("Unable to find player");
        }

        Collection<ServiceGameRequest.LaunchParameters> launchParameters = request.playerLaunchParameters();
        List<PlayerLaunchDetails.Automatic> launchDetails = launchParameters.stream().map(launchParameter -> {
            GamePlayer player = playerMap.get(launchParameter.playerId());
            if (player == null) {
                throw new IllegalStateException("Unable to find player");
            }
            return new PlayerLaunchDetails.Automatic(launchParameter.sessionId(), player, request.gameOptions(),
                                                     launchParameter.mapPosition(), launchParameters.size(),
                                                     launchParameter.team(), launchParameter.faction());
        }).toList();
        return new GameLaunchDetails(host, launchDetails);
    }

    private record GameLaunchDetails(
            GamePlayer host,
            List<PlayerLaunchDetails.Automatic> launchDetails
    ) {}

    private static Message<ServiceGameResponse> rejectServiceLaunch(Message<ServiceGameRequest> message) {

        return message.withPayload(
                              new ServiceGameResponse(message.getPayload().requestId(), new ServiceGameResponse.State.Rejected()))
                      .addMetadata(createOutgoingMetadata(message, "response.game.launch.rejected"));
    }

    private static @org.jspecify.annotations.Nullable OutgoingRabbitMQMetadata createOutgoingMetadata(
            Message<ServiceGameRequest> message, String fallbackRoutingKey) {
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

    private boolean reserveForGameType(int playerId, GameType.ServiceControlled gameType, Duration expiry) {
        return playerGameStateMap.compute(playerId, (_, existingGameState) -> switch (existingGameState) {
            case null -> createReservation(gameType, expiry);
            case PlayerGameState.Reserved(GameType.ServiceControlled type, _) when Objects.equals(type, gameType) ->
                    createReservation(gameType, expiry);
            default -> existingGameState;
        }) instanceof PlayerGameState.Reserved(
                GameType.ServiceControlled reservedGameType, _
        ) && Objects.equals(reservedGameType, gameType);
    }

    private PlayerGameState.Reserved createReservation(GameType.ServiceControlled gameType, Duration expiry) {
        return new PlayerGameState.Reserved(gameType, instantSource.instant().plus(expiry));
    }

    @Incoming("gpg-inbound")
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
    void hostGame(long sessionId, String title, String mapName, GameDetails gameDetails) {
        PlayerGameState existingHostState = playerGameStateMap.get(gameDetails.host().id());
        switch (existingHostState) {
            case PlayerGameState.Playing(GameHandler gameHandler) -> throw new IllegalStateException(
                    "Host already in game with id %d".formatted(gameHandler.getGameId()));
            case PlayerGameState.Reserved(GameType.ServiceControlled gameType, _) ->
                    throw new IllegalStateException("Host already reserved for game type %s".formatted(gameType));
            case null -> {}
        }

        GameHandler gameHandler = createNewGame(title, mapName, gameDetails);

        launch(gameHandler, new PlayerLaunchDetails.Manual(sessionId, gameDetails.host()));
    }

    private void launch(GameHandler gameHandler, PlayerLaunchDetails playerLaunchDetails) {
        playerGameStateMap.put(playerLaunchDetails.player().id(), new PlayerGameState.Playing(gameHandler));
        gameHandler.launch(playerLaunchDetails);
    }

    private GameHandler createNewGame(String title, String mapName, GameDetails gameDetails) {
        int gameId = nextGameId();
        GameHandler gameHandler = gameHandlerInstance.get();
        gameIdMap.put(gameId, gameHandler);
        gameHandler.initializeDetails(gameId, title, mapName, gameDetails);
        return gameHandler;
    }

    @Counted(value = "faf.games.action", extraTags = {"type", "join"})
    void joinGame(long sessionId, GamePlayer player, int gameId, @Nullable String password) {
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

        launch(gameHandler, new PlayerLaunchDetails.Manual(sessionId, player));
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
            case PlayerGameState.Reserved(GameType.ServiceControlled gameType, _) ->
                    LOG.warn("Trying to restore connection for player {} while reserved for game of type {}", playerId,
                             gameType);
            case null -> {}
        }

        if (gameHandler.updatePlayerSession(playerId, sessionId)) {
            playerGameStateMap.put(playerId, new PlayerGameState.Playing(gameHandler));
        }
    }

    Map<Integer, PlayerGameState> getPlayerGameStateMap() {
        return Map.copyOf(playerGameStateMap);
    }

    sealed interface PlayerGameState {

        record Playing(GameHandler gameHandler) implements PlayerGameState {}

        record Reserved(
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
