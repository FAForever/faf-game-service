package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.GameInfoWithFilter;
import io.micrometer.core.annotation.Counted;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.annotation.Nullable;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

    private final Instance<GameHandler> gameHandlerInstance;

    private final MultiGauge gameMultiGauge;

    private final Map<Integer, PlayerGameState> playerGameStateMap = new ConcurrentHashMap<>();
    private final Map<Integer, GameHandler> gameIdMap = new ConcurrentHashMap<>();
    private final AtomicInteger gameCounter = new AtomicInteger();

    GameTracker(@Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> outboundEmitter,
                GameTrackerRepository gameTrackerRepository, Instance<GameHandler> gameHandlerInstance,
                MeterRegistry meterRegistry) {
        this.outboundEmitter = outboundEmitter;
        this.gameTrackerRepository = gameTrackerRepository;
        this.gameHandlerInstance = gameHandlerInstance;
        this.gameMultiGauge = MultiGauge.builder("faf.games.active").register(meterRegistry);
        meterRegistry.gauge("faf.player.game", playerGameStateMap, stateMap -> stateMap.values()
                                                                                       .stream()
                                                                                       .filter(playerGameState -> playerGameState instanceof PlayerGameState.Playing)
                                                                                       .count());
    }

    @PostConstruct
    void initialize() {
        gameCounter.set(gameTrackerRepository.findMaxGameId());
    }

    @Scheduled(every = "15s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    private void updateGameMultiGauge() {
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
        if (existingHostState instanceof PlayerGameState.Playing(GameHandler gameHandler)) {
            throw new IllegalStateException("Host already in game with id %d".formatted(gameHandler.getGameId()));
        }

        GameHandler gameHandler = createNewGame(title, mapName, gameDetails);

        PlayerLaunchDetails playerLaunchDetails = new PlayerLaunchDetails(sessionId, gameDetails.host(), Map.of(), null,
                                                                          null, null, null);
        launch(gameHandler, playerLaunchDetails);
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

        launch(gameHandler, new PlayerLaunchDetails(sessionId, player, Map.of(), null, null, null, null));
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
        if (playerGameState instanceof PlayerGameState.Playing(GameHandler playerGameHandler) &&
            gameHandler != playerGameHandler) {
            LOG.warn("Trying to restore connection to game that the player is not part of");
            return;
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

    }

    private record GameGaugeTags(
            GameHandler.State state,
            String featuredMod,
            String leaderboard
    ) {}
}
