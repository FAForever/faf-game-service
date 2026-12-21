package com.faforever.server.game;

import com.faforever.server.domain.GameDesyncEntity;
import com.faforever.server.domain.TeamkillEntity;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.event.GameDesyncEvent;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.game.event.GameTeamkillEvent;
import com.faforever.server.message.service.GameLaunchResult;
import com.faforever.server.message.service.GameResultsCreate;
import com.faforever.server.micrometer.GameLifecycleEventResolver;
import io.micrometer.core.annotation.Timed;
import io.micrometer.core.aop.MeterTag;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

import java.time.Instant;
import java.util.Set;

@ApplicationScoped
@Slf4j
class GameStatsPublisher {

    private final GameStatsPublisherRepository gameStatsPublisherRepository;
    private final Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter;
    private final Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter;
    private final Emitter<GameResultsCreate> gameResultsCreateEmitter;

    GameStatsPublisher(GameStatsPublisherRepository gameStatsPublisherRepository,
                       @Channel("game-launch-create") Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter,
                       @Channel("game-launch-fail") Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter,
                       @Channel("game-results-create") Emitter<GameResultsCreate> gameResultsCreateEmitter) {
        this.gameStatsPublisherRepository = gameStatsPublisherRepository;
        this.gameLaunchCreateEmitter = gameLaunchCreateEmitter;
        this.gameLaunchFailEmitter = gameLaunchFailEmitter;
        this.gameResultsCreateEmitter = gameResultsCreateEmitter;
    }

    @Timed(value = "faf.game.stats.publish")
    void gameLifecycleEvent(@MeterTag(value = "cycle", resolver = GameLifecycleEventResolver.class) @Observes
                            @Priority(Interceptor.Priority.PLATFORM_AFTER) GameLifecycleEvent event) {
        try {
            switch (event) {
                case GameLifecycleEvent.Launched(
                        int gameId, GameDetails details, Instant launchedAt, GameLaunchStats launchStats
                ) -> {
                    gameStatsPublisherRepository.saveLaunchStats(gameId, launchedAt, launchStats, details);
                    gameLaunchCreateEmitter.send(new GameLaunchResult.Success(gameId));
                }
                case GameLifecycleEvent.Cancelled(int gameId, Set<Integer> failedPlayerIds) ->
                        gameLaunchFailEmitter.send(new GameLaunchResult.Failure(gameId, failedPlayerIds));
                case GameLifecycleEvent.Finished(
                        int gameId, GameDetails details, Instant endedAt, GameFinishStats finishStats
                ) -> {
                    gameStatsPublisherRepository.saveFinishStats(gameId, endedAt, finishStats);
                    if (finishStats.outcomeStats() instanceof GameOutcomeStats.NonCoop) {
                        gameResultsCreateEmitter.send(
                                new GameResultsCreate(gameId, details.leaderboard().technicalName()));
                    }
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("Unable to save stats for game update event: {}", event, e);
        }
    }

    void teamkill(@Observes GameTeamkillEvent event) {
        try {
            gameStatsPublisherRepository.insertTeamkill(
                    new TeamkillEntity(event.teamkillerId(), event.victimId(), event.gameId(), event.gameTime()));
        } catch (RuntimeException e) {
            LOG.warn("Unable to save teamkill: {}", event, e);
        }
    }

    void desync(@Observes GameDesyncEvent event) {
        try {
            gameStatsPublisherRepository.insertDesync(
                    new GameDesyncEntity(event.gameId(), event.playerId(), event.reportedAt(), event.gameTime()));
        } catch (RuntimeException e) {
            LOG.warn("Unable to save desync: {}", event, e);
        }
    }
}
