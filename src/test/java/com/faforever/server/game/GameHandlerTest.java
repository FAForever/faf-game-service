package com.faforever.server.game;

import com.faforever.server.testutil.ManualScheduledExecutorService;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.PrintStream;
import java.time.Duration;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

@NullMarked
@QuarkusComponentTest
class GameHandlerTest {

    @Inject
    ManualScheduledExecutorService scheduledExecutorService;

    @Test
    void test() {
        ScheduledFuture<@Nullable Void> future1 = scheduledExecutorService.scheduleAtFixedRate(
                () -> System.out.printf("%d-%s%n", 1, scheduledExecutorService.instant()), 1, 10, TimeUnit.SECONDS);
        ScheduledFuture<@Nullable Void> future2 = scheduledExecutorService.scheduleAtFixedRate(
                () -> System.out.printf("%d-%s%n", 2, scheduledExecutorService.instant()), 2, 3, TimeUnit.SECONDS);
        Future<PrintStream> future3 = scheduledExecutorService.submit(
                () -> System.out.printf("%d-%s%n", 3, scheduledExecutorService.instant()));

        scheduledExecutorService.advance(Duration.ofSeconds(30));

        future2.cancel(false);

        scheduledExecutorService.advance(Duration.ofSeconds(30));

        System.out.println("done");
    }

    static class ExecutorProducer {
        @Produces
        ManualScheduledExecutorService executor() {
            return new ManualScheduledExecutorService();
        }
    }

}
