package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameFinishStats;
import com.faforever.server.game.dto.GameLaunchStats;
import com.faforever.server.message.service.GameLaunchResult;
import com.faforever.server.message.service.GameResultsCreate;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

import java.time.Instant;

/**
 * Records the milestones of a game's lifecycle in the database and announces them to the other services: a game that
 * launched, one that was cancelled before launching, and one that finished.
 */
@ApplicationScoped
class GameEventPublisher {

    private final GameHandlerRepository gameHandlerRepository;
    private final Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter;
    private final Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter;
    private final Emitter<GameResultsCreate> gameResultsCreateEmitter;

    GameEventPublisher(GameHandlerRepository gameHandlerRepository,
                       @Channel("game-launch-create") Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter,
                       @Channel("game-launch-fail") Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter,
                       @Channel("game-results-create") Emitter<GameResultsCreate> gameResultsCreateEmitter) {
        this.gameHandlerRepository = gameHandlerRepository;
        this.gameLaunchCreateEmitter = gameLaunchCreateEmitter;
        this.gameLaunchFailEmitter = gameLaunchFailEmitter;
        this.gameResultsCreateEmitter = gameResultsCreateEmitter;
    }

    void gameLaunched(int gameId, Instant launchedAt, GameLaunchStats launchStats, GameDetails details) {
        gameHandlerRepository.saveLaunchStats(gameId, launchedAt, launchStats, details);
        gameLaunchCreateEmitter.send(new GameLaunchResult.Success(gameId));
    }

    void gameCancelled(int gameId) {
        gameLaunchFailEmitter.send(new GameLaunchResult.Failure(gameId));
    }

    void gameFinished(int gameId, Instant endedAt, GameFinishStats finishStats, GameDetails details) {
        gameHandlerRepository.saveFinishStats(gameId, endedAt, finishStats.validity(), finishStats.teamResults());
        gameResultsCreateEmitter.send(new GameResultsCreate(gameId, details.leaderboard().technicalName()));
    }
}
