package com.faforever.server.game;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@ApplicationScoped
class GameSnapshotExecutorProducer {

    /// Runs tasks one at a time in submission order on one platform thread, so a game's snapshot writes reach the
    /// database in the order they were recorded. The thread is a daemon so it never keeps the JVM alive; the recorder
    /// finishes its writes on shutdown.
    @Produces
    @Dependent
    @GameSnapshotExecutor
    ExecutorService gameSnapshotExecutor() {
        return Executors.newSingleThreadExecutor(Thread.ofPlatform().name("game-snapshot").daemon(true).factory());
    }

    void shutdownGameSnapshotExecutor(@Disposes @GameSnapshotExecutor ExecutorService executorService) {
        executorService.shutdown();
    }
}
