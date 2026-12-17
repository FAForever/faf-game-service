package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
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

/// Owns the active [GameHandler]s and assigns their game ids.
@Slf4j
@ApplicationScoped
class GameRegistry {

    private final Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter;

    private final GameRegistryRepository gameRegistryRepository;
    private final Instance<GameHandler> gameHandlerInstance;
    private final MultiGauge gameMultiGauge;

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
                 MeterRegistry meterRegistry) {
        this.outboundEmitter = outboundEmitter;
        this.gameRegistryRepository = gameRegistryRepository;
        this.gameHandlerInstance = gameHandlerInstance;
        this.gameMultiGauge = MultiGauge.builder("faf.games.active").register(meterRegistry);
    }

    @PostConstruct
    void initialize() {
        gameCounter.set(gameRegistryRepository.findMaxGameId().orElse(1));
    }

    GameHandler create(String title, String mapName, GameDetails gameDetails) {
        GameSetup gameSetup = new GameSetup(gameCounter.incrementAndGet(), title, mapName, gameDetails);
        GameHandler gameHandler = ScopedValue.where(GAME_SETUP, gameSetup).call(gameHandlerInstance::get);
        games.put(gameSetup.gameId(), gameHandler);
        return gameHandler;
    }

    /// Recreates the game recorded in `snapshot` under its original id. Games created afterwards get higher ids.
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
            LOG.warn("Game handler not associated with game id in game registry");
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
        List<MultiGauge.Row<Number>> rows = games.values()
                                                 .stream()
                                                 .map(GameGaugeTags::of)
                                                 .collect(Collectors.groupingBy(tags -> tags, Collectors.counting()))
                                                 .entrySet()
                                                 .stream()
                                                 .map(entry -> MultiGauge.Row.of(entry.getKey().toTags(),
                                                                                 entry.getValue()))
                                                 .toList();
        gameMultiGauge.register(rows, true);
    }

    private record GameGaugeTags(
            GameHandler.State state,
            String featuredMod,
            String leaderboard
    ) {

        static GameGaugeTags of(GameHandler gameHandler) {
            GameDetails details = gameHandler.getDetails();
            return new GameGaugeTags(gameHandler.getState(), details.featuredMod().technicalName(),
                                     details.leaderboard().technicalName());
        }

        Tags toTags() {
            return Tags.of("featuredMod", featuredMod, "state", state.name(), "leaderboard", leaderboard);
        }
    }
}
