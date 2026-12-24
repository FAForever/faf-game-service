package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.instance.GameHandler;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@ApplicationScoped
class GameMetrics {

    private final MeterRegistry meterRegistry;
    private final Meter.MeterProvider<Counter> gameActionCounterProvider;
    private final Meter.MeterProvider<Counter> snapshotWriteCounterProvider;
    private final Meter.MeterProvider<Counter> gpgMessageNonActiveCounterProvider;
    private final MultiGauge activeGamesGauge;

    GameMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        this.gameActionCounterProvider = Counter.builder("faf.games.action").withRegistry(meterRegistry);
        this.snapshotWriteCounterProvider = Counter.builder("faf.game.snapshot.write").withRegistry(meterRegistry);
        this.gpgMessageNonActiveCounterProvider = Counter.builder("faf.gpg.messages.nonactive")
                                                         .withRegistry(meterRegistry);
        this.activeGamesGauge = MultiGauge.builder("faf.games.active").register(meterRegistry);
    }

    void gpgMessageNotActive(String command) {
        gpgMessageNonActiveCounterProvider.withTags("command", command).increment();
    }

    void recordGameAction(String type, boolean success) {
        gameActionCounterProvider.withTags("type", type, "result", result(success)).increment();
    }

    void recordSnapshotWrite(String type, boolean success) {
        snapshotWriteCounterProvider.withTags("type", type, "result", result(success)).increment();
    }

    /// Rows of combinations that no longer have a game are removed rather than left at their last value.
    void updateActiveGames(Collection<GameHandler> games) {
        List<MultiGauge.Row<Number>> rows = games.stream()
                                                 .map(GameGaugeTags::of)
                                                 .collect(Collectors.groupingBy(tags -> tags, Collectors.counting()))
                                                 .entrySet()
                                                 .stream()
                                                 .map(entry -> MultiGauge.Row.of(entry.getKey().toTags(),
                                                                                 entry.getValue()))
                                                 .toList();
        activeGamesGauge.register(rows, true);
    }

    /// The registry only holds `states` weakly, so the caller must keep a reference to it.
    void registerPlayerGameStates(Map<Integer, PlayerGameState> states) {
        meterRegistry.gauge("faf.player.game", states,
                            stateMap -> stateMap.values()
                                                .stream()
                                                .filter(state -> state instanceof PlayerGameState.Playing)
                                                .count());
    }

    private static String result(boolean success) {
        return success ? "success" : "failure";
    }

    private record GameGaugeTags(
            GameHandlerState state,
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
