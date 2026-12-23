package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/// The meters of the games and the players' game states.
@ApplicationScoped
class GameMetrics {

    private final MeterRegistry meterRegistry;
    private final Counter gpgDroppedMessageCounter;
    private final Meter.MeterProvider<Timer> gpgMessageProcessTimerProvider;
    private final Meter.MeterProvider<LongTaskTimer> gameTimerProvider;
    private final Meter.MeterProvider<Counter> gameEndStateCounterProvider;
    private final Meter.MeterProvider<Counter> gameActionCounterProvider;
    private final Meter.MeterProvider<Counter> snapshotWriteCounterProvider;
    private final MultiGauge activeGamesGauge;

    GameMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
        this.gpgDroppedMessageCounter = meterRegistry.counter("faf.gpg.messages.dropped");
        this.gpgMessageProcessTimerProvider = Timer.builder("faf.send")
                                                   .tag("direction", "inbound")
                                                   .publishPercentileHistogram()
                                                   .withRegistry(meterRegistry);
        this.gameTimerProvider = LongTaskTimer.builder("faf.game.duration")
                                              .minimumExpectedValue(Duration.ofMinutes(1))
                                              .maximumExpectedValue(Duration.ofHours(2))
                                              .publishPercentileHistogram()
                                              .withRegistry(meterRegistry);
        this.gameEndStateCounterProvider = Counter.builder("faf.game.end").withRegistry(meterRegistry);
        this.gameActionCounterProvider = Counter.builder("faf.games.action").withRegistry(meterRegistry);
        this.snapshotWriteCounterProvider = Counter.builder("faf.game.snapshot.write").withRegistry(meterRegistry);
        this.activeGamesGauge = MultiGauge.builder("faf.games.active").register(meterRegistry);
    }

    /// Counts a player's host, join or restore request, by its `type`.
    void recordGameAction(String type, boolean success) {
        gameActionCounterProvider.withTags("type", type, "result", result(success)).increment();
    }

    /// Counts a write of a game snapshot, by its `type` (save or delete).
    void recordSnapshotWrite(String type, boolean success) {
        snapshotWriteCounterProvider.withTags("type", type, "result", result(success)).increment();
    }

    /// Sets the active games gauge to the given games, counted by state, featured mod and leaderboard. Combinations
    /// without a game are dropped.
    void updateActiveGames(Collection<GameHandler> games) {
        List<MultiGauge.Row<Number>> rows = games.stream()
                                                 .map(GameGaugeTags::of)
                                                 .collect(Collectors.groupingBy(tags -> tags, Collectors.counting()))
                                                 .entrySet()
                                                 .stream()
                                                 .map(entry -> MultiGauge.Row.of(entry.getKey().toTags(),
                                                                                 (Number) entry.getValue()))
                                                 .toList();
        activeGamesGauge.register(rows, true);
    }

    /// Registers the gauge of the players in a game. The registry only holds `states` weakly, so the caller must keep
    /// a reference to it.
    void registerPlayerGameStates(Map<Integer, PlayerGameState> states) {
        meterRegistry.gauge("faf.player.game", states,
                            stateMap -> stateMap.values()
                                                .stream()
                                                .filter(state -> state instanceof PlayerGameState.Playing)
                                                .count());
    }

    void gpgMessageDropped() {
        gpgDroppedMessageCounter.increment();
    }

    void timeGpgMessage(String command, Runnable processing) {
        gpgMessageProcessTimerProvider.withTag("command", command).record(processing);
    }

    LongTaskTimer.Sample startGameTimer(GameDetails details) {
        return gameTimerProvider.withTags(gameTags(details)).start();
    }

    void recordGameEnd(GameDetails details, GameHandlerState endState) {
        gameEndStateCounterProvider.withTags(gameTags(details).and("state", endState.name())).increment();
    }

    private static String result(boolean success) {
        return success ? "success" : "failure";
    }

    private static Tags gameTags(GameDetails details) {
        return Tags.of("featuredMod", details.featuredMod().technicalName(), "gameType", details.gameType().type(),
                       "leaderboard", details.leaderboard().technicalName());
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
