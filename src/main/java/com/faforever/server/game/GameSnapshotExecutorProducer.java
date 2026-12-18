package com.faforever.server.game;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@ApplicationScoped
class GameSnapshotExecutorProducer {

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
