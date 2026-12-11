package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.player.GameInfoWithFilter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import io.quarkus.scheduler.Scheduled;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Owns the active {@link GameHandler}s and assigns their game ids.
 */
@Slf4j
@ApplicationScoped
public class GameRegistry {

    private final GameRegistryRepository gameRegistryRepository;
    private final Instance<GameHandler> gameHandlerInstance;
    private final MultiGauge gameMultiGauge;

    private final Map<Integer, GameHandler> games = new ConcurrentHashMap<>();
    private final AtomicInteger gameCounter = new AtomicInteger();

    GameRegistry(GameRegistryRepository gameRegistryRepository, Instance<GameHandler> gameHandlerInstance,
                 MeterRegistry meterRegistry) {
        this.gameRegistryRepository = gameRegistryRepository;
        this.gameHandlerInstance = gameHandlerInstance;
        this.gameMultiGauge = MultiGauge.builder("faf.games.active").register(meterRegistry);
    }

    @PostConstruct
    void initialize() {
        gameCounter.set(gameRegistryRepository.findMaxGameId().orElse(1));
    }

    GameHandler create(String title, String mapName, GameDetails gameDetails) {
        int gameId = gameCounter.incrementAndGet();
        GameHandler gameHandler = gameHandlerInstance.get();
        gameHandler.initializeDetails(gameId, title, mapName, gameDetails);
        games.put(gameId, gameHandler);
        return gameHandler;
    }

    @Nullable GameHandler get(int gameId) {
        return games.get(gameId);
    }

    boolean contains(int gameId) {
        return games.containsKey(gameId);
    }

    void remove(GameHandler gameHandler) {
        if (!games.remove(gameHandler.getGameId(), gameHandler)) {
            LOG.warn("Game handler not associated with game id in game registry");
            return;
        }

        gameHandlerInstance.destroy(gameHandler);
    }

    public Collection<GameInfoWithFilter> getActiveGames() {
        return games.values()
                    .stream()
                    .map(GameHandler::createGameInfo)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
    }

    @Scheduled(every = "15s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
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
