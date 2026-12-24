package com.faforever.server.game.instance;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;

@ApplicationScoped
class GameHandlerMetrics {

    private final Counter gpgDroppedMessageCounter;
    private final Meter.MeterProvider<Timer> gpgMessageProcessTimerProvider;
    private final Meter.MeterProvider<LongTaskTimer> gameTimerProvider;
    private final Meter.MeterProvider<Counter> gameEndStateCounterProvider;

    GameHandlerMetrics(MeterRegistry meterRegistry) {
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

    void timeGpgMessage(String command, Runnable processing) {
        gpgMessageProcessTimerProvider.withTag("command", command).record(processing);
    }

    LongTaskTimer.Sample startGameTimer(GameDetails details) {
        return gameTimerProvider.withTags(gameTags(details)).start();
    }

    void recordGameEnd(GameDetails details, GameHandlerState endState) {
        gameEndStateCounterProvider.withTags(gameTags(details).and("state", endState.name())).increment();
    }

    private static Tags gameTags(GameDetails details) {
        return Tags.of("featuredMod", details.featuredMod().technicalName(), "gameType", details.gameType().type(),
                       "leaderboard", details.leaderboard().technicalName());
    }
}
