package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;

/**
 * Records the metrics of every game: how long games last and the state they end in, and how inbound gpg messages are
 * processed.
 */
@ApplicationScoped
class GameMetrics {

    private final Counter gpgDroppedMessageCounter;
    private final Meter.MeterProvider<Timer> gpgMessageProcessTimerProvider;
    private final Meter.MeterProvider<LongTaskTimer> gameTimerProvider;
    private final Meter.MeterProvider<Counter> gameEndStateCounterProvider;

    GameMetrics(MeterRegistry meterRegistry) {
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
    }

    void gpgMessageDropped() {
        gpgDroppedMessageCounter.increment();
    }

    /**
     * Runs the processing of an inbound gpg message, timing it under the message's type.
     */
    void timeGpgMessage(Class<?> messageType, Runnable processing) {
        gpgMessageProcessTimerProvider.withTag("command", messageType.getSimpleName()).record(processing);
    }

    /**
     * Starts timing the duration of a game. The returned sample must be stopped when the game ends.
     */
    LongTaskTimer.Sample startGameTimer(GameDetails details) {
        return gameTimerProvider.withTags(gameTags(details)).start();
    }

    void recordGameEnd(GameDetails details, GameHandler.State endState) {
        gameEndStateCounterProvider.withTags(gameTags(details).and("state", endState.name())).increment();
    }

    private static Tags gameTags(GameDetails details) {
        return Tags.of("featuredMod", details.featuredMod().technicalName(), "gameType", details.gameType().type(),
                       "leaderboard", details.leaderboard().technicalName());
    }
}
