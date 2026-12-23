package com.faforever.server.game;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@ApplicationScoped
class GameLaunchExecutorProducer {

    /// A virtual thread per task, for the work [ServiceGameRequestHandler] does once a launch response is delivered.
    @Produces
    @Dependent
    @GameLaunchExecutor
    ExecutorService gameLaunchExecutor() {
        return Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("game-launch-", 0).factory());
    }

    void shutdownGameLaunchExecutor(@Disposes @GameLaunchExecutor ExecutorService executorService) {
        executorService.shutdown();
    }
}
