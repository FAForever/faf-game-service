package com.faforever.server.game;

import com.faforever.server.domain.CoopLeaderboardEntity;
import com.faforever.server.domain.GameOutcome;
import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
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
import com.faforever.server.game.dto.stat.GameOperationResult;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.message.client.dto.GameType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/// Tests the finish stats logic in [GameStatsPublisherRepository]'s default methods; the queries are mocked.
class GameStatsPublisherRepositoryTest {

    private static final int GAME_ID = 101;
    private static final Instant END = Instant.parse("2026-12-16T11:00:00Z");
    private static final String COOP_MAP = "scca_coop_e01.v0001";
    private static final String COOP_MAP_FILE = "maps/scca_coop_e01.v0001.zip";
    private static final int MISSION_ID = 7;
    private static final int NUM_PLAYERS = 3;
    private static final LocalTime COMPLETION_TIME = LocalTime.of(0, 42, 17);

    private static final GameDetails DETAILS = new GameDetails(new Visibility.Public(Set.of()), null,
                                                               new Leaderboard(1, "global"),
                                                               GameType.PlayerControlled.CUSTOM,
                                                               new FeaturedMod(1, "faf"), new GamePlayer(1, "host"),
                                                               new RatingRange(false, null, null));

    private final GameStatsPublisherRepository repository = Mockito.mock(GameStatsPublisherRepository.class,
                                                                         Mockito.CALLS_REAL_METHODS);

    @BeforeEach
    void setUp() {
        when(repository.findCoopMissionId(COOP_MAP_FILE)).thenReturn(Optional.of(MISSION_ID));
    }

    private static GameFinishStats coopFinish(GameValidity validity, @Nullable GameOperationResult operationResult) {
        return new GameFinishStats(new GameOutcomeStats.Coop(validity, COOP_MAP, NUM_PLAYERS, operationResult),
                                   Map.of());
    }

    private CoopLeaderboardEntity savedLeaderboardEntry() {
        ArgumentCaptor<CoopLeaderboardEntity> captor = ArgumentCaptor.captor();
        verify(repository).saveCoopLeaderboard(captor.capture());
        return captor.getValue();
    }

    private static GameLaunchStats launchStats(Set<String> simModUids) {
        return new GameLaunchStats("title", new FAFMap.Vault(1, true), GameValidity.VALID, GameVictory.DEMORALIZATION,
                                   Set.of(), simModUids);
    }

    @Test
    void testLaunchCountsAPlayOfEachSimMod() {
        repository.saveLaunchStats(GAME_ID, END, launchStats(Set.of("uid-1", "uid-2")), DETAILS);

        verify(repository).incrementModTimesPlayed(Set.of("uid-1", "uid-2"));
    }

    @Test
    void testLaunchWithoutSimModsCountsNoPlays() {
        repository.saveLaunchStats(GAME_ID, END, launchStats(Set.of()), DETAILS);

        verify(repository, never()).incrementModTimesPlayed(any());
    }

    @Test
    void testCompletedOperationIsSavedToCoopLeaderboard() {
        repository.saveFinishStats(GAME_ID, END, coopFinish(GameValidity.COOP_NOT_RANKED,
                                                            new GameOperationResult(true, true, COMPLETION_TIME)));

        CoopLeaderboardEntity entry = savedLeaderboardEntry();
        assertThat(entry.getCoopMapId(), is(MISSION_ID));
        assertThat(entry.getGameId(), is(GAME_ID));
        assertThat(entry.getNumPlayers(), is(NUM_PLAYERS));
        assertThat(entry.isSecondary(), is(true));
        assertThat(entry.getCompletionTime(), is(COMPLETION_TIME));
        verify(repository).updateGameEndStats(GAME_ID, END, GameValidity.COOP_NOT_RANKED);
    }

    @Test
    void testCompletedOperationWithoutSecondaryIsSaved() {
        repository.saveFinishStats(GAME_ID, END, coopFinish(GameValidity.COOP_NOT_RANKED,
                                                            new GameOperationResult(true, false, COMPLETION_TIME)));

        assertThat(savedLeaderboardEntry().isSecondary(), is(false));
    }

    @Test
    void testFailedPrimaryObjectiveIsNotSaved() {
        repository.saveFinishStats(GAME_ID, END, coopFinish(GameValidity.COOP_NOT_RANKED,
                                                            new GameOperationResult(false, true, COMPLETION_TIME)));

        verify(repository, never()).saveCoopLeaderboard(any());
        verify(repository).updateGameEndStats(GAME_ID, END, GameValidity.COOP_NOT_RANKED);
    }

    @Test
    void testMissingOperationResultIsNotSaved() {
        repository.saveFinishStats(GAME_ID, END, coopFinish(GameValidity.COOP_NOT_RANKED, null));

        verify(repository, never()).saveCoopLeaderboard(any());
        verify(repository).updateGameEndStats(GAME_ID, END, GameValidity.COOP_NOT_RANKED);
    }

    static final List<GameValidity> INVALID_COOP_VALIDITIES = List.of(GameValidity.TOO_MANY_DESYNCS,
                                                                      GameValidity.WRONG_DIFFICULTY,
                                                                      GameValidity.SPAWN_NOT_FIXED,
                                                                      GameValidity.CHEATS_ENABLED);

    @ParameterizedTest
    @FieldSource("INVALID_COOP_VALIDITIES")
    void testInvalidCoopGameIsNotSaved(GameValidity validity) {
        repository.saveFinishStats(GAME_ID, END, coopFinish(validity,
                                                            new GameOperationResult(true, true, COMPLETION_TIME)));

        verify(repository, never()).findCoopMissionId(anyString());
        verify(repository, never()).saveCoopLeaderboard(any());
        verify(repository).updateGameEndStats(GAME_ID, END, validity);
    }

    @Test
    void testMapThatIsNotACoopMissionIsNotSaved() {
        when(repository.findCoopMissionId(COOP_MAP_FILE)).thenReturn(Optional.empty());

        repository.saveFinishStats(GAME_ID, END, coopFinish(GameValidity.COOP_NOT_RANKED,
                                                            new GameOperationResult(true, true, COMPLETION_TIME)));

        verify(repository, never()).saveCoopLeaderboard(any());
    }

    @Test
    void testCoopGameDoesNotUpdatePlayerOutcomes() {
        repository.saveFinishStats(GAME_ID, END, coopFinish(GameValidity.COOP_NOT_RANKED,
                                                            new GameOperationResult(true, true, COMPLETION_TIME)));

        verify(repository, never()).updateGamePlayerOutcome(anyInt(), anyInt(), any(), anyInt(), any());
    }

    @Test
    void testNonCoopGameUpdatesValidityAndPlayerOutcomes() {
        SlotHolder.Player winner = new SlotHolder.Player(1);
        SlotHolder.Player loser = new SlotHolder.Player(2);
        GameFinishStats finishStats = new GameFinishStats(new GameOutcomeStats.NonCoop(GameValidity.VALID, Set.of(
                new TeamResult(Map.of(winner, new TeamResult.ArmyResult(TeamResult.Outcome.VICTORY, 10))),
                new TeamResult(Map.of(loser, new TeamResult.ArmyResult(TeamResult.Outcome.DEFEAT, -10))))),
                                                          Map.of());

        repository.saveFinishStats(GAME_ID, END, finishStats);

        verify(repository).updateGameEndStats(GAME_ID, END, GameValidity.VALID);
        verify(repository).updateGamePlayerOutcome(1, GAME_ID, END, 10, GameOutcome.VICTORY);
        verify(repository).updateGamePlayerOutcome(2, GAME_ID, END, -10, GameOutcome.DEFEAT);
        verify(repository, never()).saveCoopLeaderboard(any());
    }

    @Test
    void testNonCoopGameSkipsAiOutcomes() {
        SlotHolder.AI ai = new SlotHolder.AI("AI: Rufus");
        GameFinishStats finishStats = new GameFinishStats(new GameOutcomeStats.NonCoop(GameValidity.HAS_AI_PLAYERS,
                                                                                       Set.of(new TeamResult(Map.of(
                                                                                               ai,
                                                                                               new TeamResult.ArmyResult(
                                                                                                       TeamResult.Outcome.VICTORY,
                                                                                                       10))))),
                                                          Map.of());

        repository.saveFinishStats(GAME_ID, END, finishStats);

        verify(repository).updateGameEndStats(GAME_ID, END, GameValidity.HAS_AI_PLAYERS);
        verify(repository, never()).updateGamePlayerOutcome(anyInt(), anyInt(), any(), anyInt(), any());
    }
}
