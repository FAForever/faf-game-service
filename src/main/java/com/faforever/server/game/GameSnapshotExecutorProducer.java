package com.faforever.server.game;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@ApplicationScoped
class GameSnapshotExecutorProducer {

    /// A virtual thread per task. [GameSnapshotRecorder] keeps each game to one task.
    @Produces
    @Dependent
    @GameSnapshotExecutor
    ExecutorService gameSnapshotExecutor() {
        return Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("game-snapshot-", 0).factory());
    }

    void shutdownGameSnapshotExecutor(@Disposes @GameSnapshotExecutor ExecutorService executorService) {
        executorService.shutdown();
    }
}
