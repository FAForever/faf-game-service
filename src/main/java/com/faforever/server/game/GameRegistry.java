package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.interceptor.Interceptor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

@Slf4j
@ApplicationScoped
class GameRegistry {

    private final Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter;

    private final GameRegistryRepository gameRegistryRepository;
    private final Instance<GameHandler> gameHandlerInstance;
    private final GameMetrics gameMetrics;

    private final Map<Integer, GameHandler> games = new ConcurrentHashMap<>();
    private final AtomicInteger gameCounter = new AtomicInteger();

    /// The setup of the game [#create] or [#restore] is creating, bound only while it creates the game's handler.
    private static final ScopedValue<GameSetup> GAME_SETUP = ScopedValue.newInstance();

    /// Produces the setup of the game being created, which the `@Dependent` [GameHandler] and the beans
    /// created with it are injected with. Fails if injected anywhere outside [#create] and [#restore].
    @Produces
    @Dependent
    static GameSetup gameSetup() {
        return GAME_SETUP.orElseThrow(
                () -> new IllegalStateException("GameSetup can only be injected while a game is being created"));
    }

    GameRegistry(@Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter,
                 GameRegistryRepository gameRegistryRepository, Instance<GameHandler> gameHandlerInstance,
                 GameMetrics gameMetrics) {
        this.outboundEmitter = outboundEmitter;
        this.gameRegistryRepository = gameRegistryRepository;
        this.gameHandlerInstance = gameHandlerInstance;
        this.gameMetrics = gameMetrics;
    }

    @PostConstruct
    void initialize() {
        gameCounter.set(gameRegistryRepository.findMaxGameId().orElse(1));
    }

    GameHandler create(String title, String mapName, GameDetails gameDetails) {
        GameSetup gameSetup = new GameSetup(gameCounter.incrementAndGet(), title, mapName, gameDetails);
        GameHandler gameHandler = ScopedValue.where(GAME_SETUP, gameSetup).call(gameHandlerInstance::get);
        games.put(gameSetup.gameId(), gameHandler);
        LOG.info("Created {} game {} '{}' on map {} with featured mod {} hosted by player {}",
                 gameDetails.gameType(), gameSetup.gameId(), title, mapName, gameDetails.featuredMod().technicalName(),
                 gameDetails.host().id());
        return gameHandler;
    }

    GameHandler restore(GameSnapshot snapshot) {
        int gameId = snapshot.gameId();
        if (games.containsKey(gameId)) {
            throw new IllegalStateException("Game %d already exists".formatted(gameId));
        }

        GameSnapshot.Settings settings = snapshot.settings();
        GameSetup gameSetup = new GameSetup(gameId, settings.title(), settings.mapFolderName(),
                                            snapshot.details().toGameDetails());
        GameHandler gameHandler = ScopedValue.where(GAME_SETUP, gameSetup).call(gameHandlerInstance::get);
        games.put(gameId, gameHandler);
        gameCounter.accumulateAndGet(gameId, Math::max);
        gameHandler.restore(snapshot);
        return gameHandler;
    }

    @Nullable GameHandler get(int gameId) {
        return games.get(gameId);
    }

    boolean contains(int gameId) {
        return games.containsKey(gameId);
    }

    @SuppressWarnings("unused")
    void onGameClosed(@Observes @Priority(Interceptor.Priority.PLATFORM_BEFORE) GameLifecycleEvent.Closed event) {
        GameHandler removed = games.remove(event.gameId());
        if (removed == null) {
            LOG.warn("Closed game {} is not in the game registry", event.gameId());
            return;
        }
        gameHandlerInstance.destroy(removed);
    }

    @SuppressWarnings("unused")
    void onPlayerNewSession(@Observes PlayerSessionLifecycleEvent.New event) {
        GameMessage.GameInfoList visibleGames = games.values()
                                                     .stream()
                                                     .filter(gameHandler -> gameHandler.isVisibleToPlayer(
                                                             event.playerId(), leaderboard -> event.initialRatings()
                                                                                                   .get(leaderboard.id())))
                                                     .map(GameHandler::getGameInfo)
                                                     .collect(Collectors.collectingAndThen(Collectors.toSet(),
                                                                                           GameMessage.GameInfoList::new));
        outboundEmitter.send(OutboundGameMessage.forSession(event.sessionId(), visibleGames));
    }

    @Scheduled(every = "15s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @RunOnVirtualThread
    void updateGameMultiGauge() {
        gameMetrics.updateActiveGames(List.copyOf(games.values()));
    }
}
