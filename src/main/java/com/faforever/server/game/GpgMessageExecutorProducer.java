package com.faforever.server.game;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@ApplicationScoped
class GpgMessageExecutorProducer {

    private final AtomicLong executorCount = new AtomicLong();

    /**
     * Produces a new executor for each injection point that runs tasks in submission order on a single virtual
     * thread. Tasks submitted once the queue is full or after shutdown are rejected with a
     * {@link java.util.concurrent.RejectedExecutionException}.
     */
    @Produces
    @Dependent
    @GpgMessageExecutor
    ExecutorService gpgMessageExecutor(
            @ConfigProperty(name = "faf.max-message-queue-size") int maxMessageQueueSize) {
        int queueSize = maxMessageQueueSize == 0 ? Integer.MAX_VALUE : maxMessageQueueSize;
        long executorId = executorCount.incrementAndGet();
        return new ThreadPoolExecutor(0, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(queueSize),
                                      Thread.ofVirtual().name("gpg-" + executorId + "-", 0).factory());
    }

    void shutdownGpgMessageExecutor(@Disposes @GpgMessageExecutor ExecutorService executorService) {
        executorService.shutdownNow();
    }
}
