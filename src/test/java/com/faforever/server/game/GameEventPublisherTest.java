package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.game.dto.FAFMap;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameFinishStats;
import com.faforever.server.game.dto.GameLaunchStats;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GamePlayerStats;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.RatingRange;
import com.faforever.server.game.dto.SlotHolder;
import com.faforever.server.game.dto.TeamResult;
import com.faforever.server.game.dto.Visibility;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.service.GameLaunchResult;
import com.faforever.server.message.service.GameResultsCreate;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@QuarkusComponentTest
class GameEventPublisherTest {

    private static final int GAME_ID = 101;
    private static final Instant INSTANT = Instant.parse("2026-01-01T00:00:00Z");
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final Leaderboard GLOBAL = new Leaderboard(1, "global");
    private static final GameDetails DETAILS = new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL,
                                                               GameType.PlayerControlled.CUSTOM,
                                                               new FeaturedMod(1, "faf"), HOST,
                                                               new RatingRange(false, null, null));
    private static final SlotHolder.Player HOST_HOLDER = new SlotHolder.Player(HOST.id());
    private static final GameLaunchStats LAUNCH_STATS = new GameLaunchStats("title", new FAFMap.Vault(1, true),
                                                                            GameValidity.VALID,
                                                                            GameVictory.DEMORALIZATION, Set.of(
            new GamePlayerStats(HOST_HOLDER, 1, 1, 2, 1, 1)));
    private static final GameFinishStats FINISH_STATS = new GameFinishStats(GameValidity.VALID, Set.of(
            new TeamResult(Map.of(HOST_HOLDER, new TeamResult.ArmyResult(TeamResult.Outcome.VICTORY, 10)))));

    @Inject
    GameEventPublisher gameEventPublisher;

    @InjectMock
    GameHandlerRepository gameHandlerRepository;
    @InjectMock
    Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter;
    @InjectMock
    Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter;
    @InjectMock
    Emitter<GameResultsCreate> gameResultsCreateEmitter;

    @Test
    void testGameLaunchedSavesStatsBeforeAnnouncingLaunch() {
        gameEventPublisher.gameLaunched(GAME_ID, INSTANT, LAUNCH_STATS, DETAILS);

        InOrder inOrder = inOrder(gameHandlerRepository, gameLaunchCreateEmitter);
        inOrder.verify(gameHandlerRepository).saveLaunchStats(GAME_ID, INSTANT, LAUNCH_STATS, DETAILS);
        inOrder.verify(gameLaunchCreateEmitter).send(new GameLaunchResult.Success(GAME_ID));
        verifyNoInteractions(gameLaunchFailEmitter, gameResultsCreateEmitter);
    }

    @Test
    void testGameCancelledAnnouncesLaunchFailure() {
        gameEventPublisher.gameCancelled(GAME_ID);

        verify(gameLaunchFailEmitter).send(new GameLaunchResult.Failure(GAME_ID));
        verifyNoInteractions(gameHandlerRepository, gameLaunchCreateEmitter, gameResultsCreateEmitter);
    }

    @Test
    void testGameFinishedSavesStatsBeforeRequestingResults() {
        gameEventPublisher.gameFinished(GAME_ID, INSTANT, FINISH_STATS, DETAILS);

        InOrder inOrder = inOrder(gameHandlerRepository, gameResultsCreateEmitter);
        inOrder.verify(gameHandlerRepository)
               .saveFinishStats(GAME_ID, INSTANT, FINISH_STATS.validity(), FINISH_STATS.teamResults());
        inOrder.verify(gameResultsCreateEmitter).send(new GameResultsCreate(GAME_ID, GLOBAL.technicalName()));
        verifyNoInteractions(gameLaunchCreateEmitter, gameLaunchFailEmitter);
    }
}
