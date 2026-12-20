package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.domain.TeamkillEntity;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.FAFMap;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.game.event.GameTeamkillEvent;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.service.GameLaunchResult;
import com.faforever.server.message.service.GameResultsCreate;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@QuarkusComponentTest
class GameStatsPublisherTest {

    private static final int GAME_ID = 101;
    private static final Instant INSTANT = Instant.EPOCH;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final Leaderboard GLOBAL = new Leaderboard(1, "global");
    private static final GameDetails DETAILS = new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL,
                                                               GameType.PlayerControlled.CUSTOM,
                                                               new FeaturedMod(1, "faf"), HOST,
                                                               new RatingRange(false, null, null));
    private static final SlotHolder.Player HOST_HOLDER = new SlotHolder.Player(HOST.id());
    private static final GameLaunchStats LAUNCH_STATS = new GameLaunchStats("title", new FAFMap.Vault(1, true),
                                                                            GameValidity.VALID,
                                                                            GameVictory.DEMORALIZATION,
                                                                            Set.of(new GamePlayerStats(HOST_HOLDER, 1,
                                                                                                       1, 2, 1, 1)),
                                                                            Set.of("mod-uid"));
    private static final GameFinishStats FINISH_STATS = new GameFinishStats(
            new GameOutcomeStats.NonCoop(GameValidity.VALID, Set.of(new TeamResult(
                    Map.of(HOST_HOLDER, new TeamResult.ArmyResult(TeamResult.Outcome.VICTORY, 10))))), Map.of());

    @Inject
    GameStatsPublisher gameStatsPublisher;

    @InjectMock
    GameStatsPublisherRepository gameStatsPublisherRepository;
    @InjectMock
    Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter;
    @InjectMock
    Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter;
    @InjectMock
    Emitter<GameResultsCreate> gameResultsCreateEmitter;

    @Test
    void testGameLaunchedSavesStatsBeforeAnnouncingLaunch() {
        gameStatsPublisher.gameLifecycleEvent(new GameLifecycleEvent.Launched(GAME_ID, DETAILS, INSTANT, LAUNCH_STATS));

        InOrder inOrder = inOrder(gameStatsPublisherRepository, gameLaunchCreateEmitter);
        inOrder.verify(gameStatsPublisherRepository).saveLaunchStats(GAME_ID, INSTANT, LAUNCH_STATS, DETAILS);
        inOrder.verify(gameLaunchCreateEmitter).send(new GameLaunchResult.Success(GAME_ID));
        verifyNoInteractions(gameLaunchFailEmitter, gameResultsCreateEmitter);
    }

    @Test
    void testTeamkillIsSaved() {
        gameStatsPublisher.teamkill(new GameTeamkillEvent(GAME_ID, 1, 2, 300));

        ArgumentCaptor<TeamkillEntity> captor = ArgumentCaptor.captor();
        verify(gameStatsPublisherRepository).insertTeamkill(captor.capture());
        TeamkillEntity teamkill = captor.getValue();
        assertEquals(1, teamkill.getTeamkillerId());
        assertEquals(2, teamkill.getVictimId());
        assertEquals(GAME_ID, teamkill.getGameId());
        assertEquals(300, teamkill.getGameTime());
    }

    @Test
    void testTeamkillSaveFailureIsNotThrown() {
        doThrow(new IllegalStateException("database down")).when(gameStatsPublisherRepository).insertTeamkill(any());

        assertDoesNotThrow(() -> gameStatsPublisher.teamkill(new GameTeamkillEvent(GAME_ID, 1, 2, 300)));
    }

    @Test
    void testGameCancelledAnnouncesLaunchFailure() {
        gameStatsPublisher.gameLifecycleEvent(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(HOST.id())));

        verify(gameLaunchFailEmitter).send(new GameLaunchResult.Failure(GAME_ID, Set.of(HOST.id())));
        verifyNoInteractions(gameStatsPublisherRepository, gameLaunchCreateEmitter, gameResultsCreateEmitter);
    }

    @Test
    void testGameFinishedSavesStatsBeforeRequestingResults() {
        gameStatsPublisher.gameLifecycleEvent(new GameLifecycleEvent.Finished(GAME_ID, DETAILS, INSTANT, FINISH_STATS));

        InOrder inOrder = inOrder(gameStatsPublisherRepository, gameResultsCreateEmitter);
        inOrder.verify(gameStatsPublisherRepository).saveFinishStats(GAME_ID, INSTANT, FINISH_STATS);
        inOrder.verify(gameResultsCreateEmitter).send(new GameResultsCreate(GAME_ID, GLOBAL.technicalName()));
        verifyNoInteractions(gameLaunchCreateEmitter, gameLaunchFailEmitter);
    }
}
