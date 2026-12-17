package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.dto.ResultDetails;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

class GameResultsTest {

    static final int PLAYER_1 = 1;
    static final int PLAYER_2 = 2;
    static final int PLAYER_3 = 3;
    static final int PLAYER_4 = 4;
    static final int TEAM_1 = 2;
    static final int TEAM_2 = 3;
    static final int DEFAULT_FACTION = 1;

    static final ResultDetails.Outcome VICTORY = ResultDetails.Outcome.Known.VICTORY;
    static final ResultDetails.Outcome DEFEAT = ResultDetails.Outcome.Known.DEFEAT;
    static final ResultDetails.Outcome DRAW = ResultDetails.Outcome.Known.DRAW;
    static final ResultDetails.Outcome MUTUAL_DRAW = ResultDetails.Outcome.Known.MUTUAL_DRAW;
    static final ResultDetails.Outcome UNKNOWN = new ResultDetails.Outcome.Unknown("unknown");

    static final TeamResult.ArmyResult UNKNOWN_RESULT = new TeamResult.ArmyResult(TeamResult.Outcome.UNKNOWN, 0);

    static final SlotHolder.Player HOLDER_1 = new SlotHolder.Player(PLAYER_1);
    static final SlotHolder.Player HOLDER_2 = new SlotHolder.Player(PLAYER_2);
    static final SlotHolder.Player HOLDER_3 = new SlotHolder.Player(PLAYER_3);
    static final SlotHolder.Player HOLDER_4 = new SlotHolder.Player(PLAYER_4);

    /// A 1v1 where each player's army matches their player id.
    static final List<GamePlayerStats> ONE_VS_ONE = List.of(stats(HOLDER_1, TEAM_1, 1), stats(HOLDER_2, TEAM_2, 2));

    private final GameResults gameResults = new GameResults();

    /// Creates the stats for a slot holder, using the army as the slot and color and [#DEFAULT_FACTION] as the
    /// faction.
    private static GamePlayerStats stats(SlotHolder.Occupied slotHolder, int team, int army) {
        return new GamePlayerStats(slotHolder, DEFAULT_FACTION, army, team, army, army);
    }

    @Test
    void testRestoreFromSnapshot() {
        gameResults.handleGameResults(PLAYER_1, new GPGMessage.GameResult(1, new ResultDetails(VICTORY, 10,
                                                                                               List.of("recall"))));
        gameResults.handleGameResults(PLAYER_2, new GPGMessage.GameResult(1, new ResultDetails(UNKNOWN, 5, List.of())));
        gameResults.handleGameResults(PLAYER_2, new GPGMessage.GameResult(2, new ResultDetails(MUTUAL_DRAW, -1,
                                                                                               List.of())));
        gameResults.recordDesync();

        GameResults restored = new GameResults();
        restored.restore(gameResults.snapshot());

        assertThat(Set.copyOf(restored.snapshot().reported()), is(Set.copyOf(gameResults.snapshot().reported())));
        assertThat(restored.snapshot().desyncs(), is(1L));
        assertThat(restored.computeFinishStats(ONE_VS_ONE), is(gameResults.computeFinishStats(ONE_VS_ONE)));
    }

    @Test
    void testRestoreFromSnapshotWithTooManyDesyncs() {
        for (int i = 0; i <= GameResults.MAX_DESYNCS; i++) {
            gameResults.recordDesync();
        }

        GameResults restored = new GameResults();
        restored.restore(gameResults.snapshot());

        assertThat(restored.computeFinishStats(ONE_VS_ONE).validity(), is(GameValidity.TOO_MANY_DESYNCS));
    }

    private GameFinishStats computeFinishStats(long desyncs) {
        for (long i = 0; i < desyncs; i++) {
            gameResults.recordDesync();
        }
        return gameResults.computeFinishStats(ONE_VS_ONE);
    }

    private Set<TeamResult> computeTeamResults(Collection<GamePlayerStats> playerStats) {
        return gameResults.computeFinishStats(playerStats).teamResults();
    }

    /// Reports a decisive [#ONE_VS_ONE] where both players agree that [#PLAYER_1] won.
    private void reportAgreedVictory() {
        report(PLAYER_1, 1, VICTORY, 10);
        report(PLAYER_1, 2, DEFEAT, -10);
        report(PLAYER_2, 1, VICTORY, 10);
        report(PLAYER_2, 2, DEFEAT, -10);
    }

    private static ResultDetails result(ResultDetails.Outcome outcome, int score) {
        return new ResultDetails(outcome, score, List.of());
    }

    private static TeamResult.ArmyResult armyResult(TeamResult.Outcome outcome, int score) {
        return new TeamResult.ArmyResult(outcome, score);
    }

    private void report(int playerId, int army, ResultDetails.Outcome outcome, int score) {
        report(playerId, army, result(outcome, score));
    }

    private void report(int playerId, int army, ResultDetails resultDetails) {
        gameResults.handleGameResults(playerId, new GPGMessage.GameResult(army, resultDetails));
    }

    /// @param reports  results reported for army 1, each from a different player
    /// @param expected the army result expected for army 1
    record ArmyVoteCase(
            String description,
            List<ResultDetails> reports,
            TeamResult.ArmyResult expected
    ) {
        @Override
        public String toString() {
            return description;
        }
    }

    static final List<ArmyVoteCase> ARMY_VOTES = List.of(
            new ArmyVoteCase("Single victory", List.of(result(VICTORY, 10)),
                             armyResult(TeamResult.Outcome.VICTORY, 10)),
            new ArmyVoteCase("Single defeat", List.of(result(DEFEAT, 10)), armyResult(TeamResult.Outcome.DEFEAT, 10)),
            new ArmyVoteCase("Single draw", List.of(result(DRAW, 10)), armyResult(TeamResult.Outcome.DRAW, 10)),
            new ArmyVoteCase("Single mutual draw", List.of(result(MUTUAL_DRAW, 10)),
                             armyResult(TeamResult.Outcome.DRAW, 10)),
            new ArmyVoteCase("Single unknown outcome", List.of(result(UNKNOWN, 10)),
                             armyResult(TeamResult.Outcome.UNKNOWN, 10)),
            new ArmyVoteCase("Unanimous victory", List.of(result(VICTORY, 10), result(VICTORY, 10)),
                             armyResult(TeamResult.Outcome.VICTORY, 10)),
            new ArmyVoteCase("One against one is unknown", List.of(result(VICTORY, 10), result(DEFEAT, 10)),
                             armyResult(TeamResult.Outcome.UNKNOWN, 10)), new ArmyVoteCase("Two against one wins",
                                                                                           List.of(result(VICTORY, 10),
                                                                                                   result(VICTORY, 10),
                                                                                                   result(DEFEAT, 10)),
                                                                                           armyResult(
                                                                                                   TeamResult.Outcome.VICTORY,
                                                                                                   10)),
            new ArmyVoteCase("Two against one each wins",
                             List.of(result(DEFEAT, 10), result(DEFEAT, 10), result(VICTORY, 10), result(DRAW, 10)),
                             armyResult(TeamResult.Outcome.DEFEAT, 10)), new ArmyVoteCase("Two against two is unknown",
                                                                                          List.of(result(VICTORY, 10),
                                                                                                  result(VICTORY, 10),
                                                                                                  result(DEFEAT, 10),
                                                                                                  result(DEFEAT, 10)),
                                                                                          armyResult(
                                                                                                  TeamResult.Outcome.UNKNOWN,
                                                                                                  10)),
            new ArmyVoteCase("Four against two is unknown",
                             List.of(result(VICTORY, 10), result(VICTORY, 10), result(VICTORY, 10), result(VICTORY, 10),
                                     result(DEFEAT, 10), result(DEFEAT, 10)),
                             armyResult(TeamResult.Outcome.UNKNOWN, 10)), new ArmyVoteCase("Five against two wins",
                                                                                           List.of(result(VICTORY, 10),
                                                                                                   result(VICTORY, 10),
                                                                                                   result(VICTORY, 10),
                                                                                                   result(VICTORY, 10),
                                                                                                   result(VICTORY, 10),
                                                                                                   result(DEFEAT, 10),
                                                                                                   result(DEFEAT, 10)),
                                                                                           armyResult(
                                                                                                   TeamResult.Outcome.VICTORY,
                                                                                                   10)),
            new ArmyVoteCase("Majority unknown outcome is unknown",
                             List.of(result(UNKNOWN, 10), result(UNKNOWN, 10), result(VICTORY, 10)),
                             armyResult(TeamResult.Outcome.UNKNOWN, 10)), new ArmyVoteCase("Majority score is used",
                                                                                           List.of(result(VICTORY, 10),
                                                                                                   result(VICTORY, 10),
                                                                                                   result(VICTORY, 20)),
                                                                                           armyResult(
                                                                                                   TeamResult.Outcome.VICTORY,
                                                                                                   10)),
            new ArmyVoteCase("Tied score uses highest", List.of(result(VICTORY, 10), result(VICTORY, 20)),
                             armyResult(TeamResult.Outcome.VICTORY, 20)),
            new ArmyVoteCase("Score is used when outcome is unknown", List.of(result(VICTORY, 5), result(DEFEAT, 5)),
                             armyResult(TeamResult.Outcome.UNKNOWN, 5)),
            new ArmyVoteCase("No votes is unknown", List.of(), UNKNOWN_RESULT));

    @ParameterizedTest
    @FieldSource("ARMY_VOTES")
    void computeArmyOutcomeFromVotes(ArmyVoteCase armyVoteCase) {
        assertThat(GameResults.computeArmyOutcome(armyVoteCase.reports()), is(armyVoteCase.expected()));
    }

    record OutcomeConversionCase(
            ResultDetails.Outcome outcome,
            TeamResult.Outcome expected
    ) {}

    static final List<OutcomeConversionCase> OUTCOME_CONVERSIONS = List.of(
            new OutcomeConversionCase(VICTORY, TeamResult.Outcome.VICTORY),
            new OutcomeConversionCase(DEFEAT, TeamResult.Outcome.DEFEAT),
            new OutcomeConversionCase(DRAW, TeamResult.Outcome.DRAW),
            new OutcomeConversionCase(MUTUAL_DRAW, TeamResult.Outcome.DRAW),
            new OutcomeConversionCase(UNKNOWN, TeamResult.Outcome.UNKNOWN),
            new OutcomeConversionCase(new ResultDetails.Outcome.Unknown(""), TeamResult.Outcome.UNKNOWN));

    @ParameterizedTest
    @FieldSource("OUTCOME_CONVERSIONS")
    void convertToOutcomeResultMapsOutcome(OutcomeConversionCase outcomeConversionCase) {
        assertThat(GameResults.convertToOutcomeResult(outcomeConversionCase.outcome()),
                   is(outcomeConversionCase.expected()));
    }

    @Test
    void noPlayersHaveNoTeamResults() {
        report(PLAYER_1, 1, VICTORY, 10);

        assertThat(computeTeamResults(List.of()), is(Set.of()));
    }

    @Test
    void noReportsAreUnknown() {
        assertThat(computeTeamResults(ONE_VS_ONE),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, UNKNOWN_RESULT)),
                             new TeamResult(Map.of(HOLDER_2, UNKNOWN_RESULT)))));
    }

    @Test
    void teamWithNoReportsIsUnknown() {
        List<GamePlayerStats> team = List.of(stats(HOLDER_1, TEAM_1, 1), stats(HOLDER_2, TEAM_1, 2));

        assertThat(computeTeamResults(team),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, UNKNOWN_RESULT, HOLDER_2, UNKNOWN_RESULT)))));
    }

    @Test
    void unreportedTeamMemberIsUnknown() {
        List<GamePlayerStats> team = List.of(stats(HOLDER_1, TEAM_1, 1), stats(HOLDER_2, TEAM_1, 2));
        report(PLAYER_1, 1, DEFEAT, 3);

        assertThat(computeTeamResults(team), is(Set.of(
                new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.DEFEAT, 3), HOLDER_2, UNKNOWN_RESULT)))));
    }

    @Test
    void oneVsOneHasResultPerPlayer() {
        report(PLAYER_1, 1, VICTORY, 10);
        report(PLAYER_1, 2, DEFEAT, -10);
        report(PLAYER_2, 1, VICTORY, 10);
        report(PLAYER_2, 2, DEFEAT, -10);

        assertThat(computeTeamResults(ONE_VS_ONE),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.VICTORY, 10))),
                             new TeamResult(Map.of(HOLDER_2, armyResult(TeamResult.Outcome.DEFEAT, -10))))));
    }

    @Test
    void teamsAreComputedIndependently() {
        List<GamePlayerStats> twoVsTwo = List.of(stats(HOLDER_1, TEAM_1, 1), stats(HOLDER_2, TEAM_1, 2),
                                                 stats(HOLDER_3, TEAM_2, 3), stats(HOLDER_4, TEAM_2, 4));
        report(PLAYER_1, 1, VICTORY, 5);
        report(PLAYER_2, 2, DEFEAT, 3);
        report(PLAYER_3, 3, DEFEAT, 2);
        report(PLAYER_4, 4, DEFEAT, 1);

        assertThat(computeTeamResults(twoVsTwo), is(Set.of(new TeamResult(
                Map.of(HOLDER_1, armyResult(TeamResult.Outcome.VICTORY, 5), HOLDER_2,
                       armyResult(TeamResult.Outcome.DEFEAT, 3))), new TeamResult(
                Map.of(HOLDER_3, armyResult(TeamResult.Outcome.DEFEAT, 2), HOLDER_4,
                       armyResult(TeamResult.Outcome.DEFEAT, 1))))));
    }

    @Test
    void ffaPlayersHaveOwnTeamResults() {
        List<GamePlayerStats> ffa = List.of(stats(HOLDER_1, GameSettings.FFA_TEAM, 1),
                                            stats(HOLDER_2, GameSettings.FFA_TEAM, 2),
                                            stats(HOLDER_3, GameSettings.FFA_TEAM, 3));
        report(PLAYER_1, 1, VICTORY, 10);
        report(PLAYER_2, 2, DEFEAT, 5);

        assertThat(computeTeamResults(ffa),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.VICTORY, 10))),
                             new TeamResult(Map.of(HOLDER_2, armyResult(TeamResult.Outcome.DEFEAT, 5))),
                             new TeamResult(Map.of(HOLDER_3, UNKNOWN_RESULT)))));
    }

    @Test
    void ffaPlayersAndTeamsAreComputedTogether() {
        List<GamePlayerStats> mixed = List.of(stats(HOLDER_1, GameSettings.FFA_TEAM, 1),
                                              stats(HOLDER_2, TEAM_1, 2), stats(HOLDER_3, TEAM_1, 3));
        report(PLAYER_1, 1, DEFEAT, 1);
        report(PLAYER_2, 2, VICTORY, 2);
        report(PLAYER_3, 3, DEFEAT, 3);

        assertThat(computeTeamResults(mixed),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.DEFEAT, 1))), new TeamResult(
                           Map.of(HOLDER_2, armyResult(TeamResult.Outcome.VICTORY, 2), HOLDER_3,
                                  armyResult(TeamResult.Outcome.DEFEAT, 3))))));
    }

    @Test
    void aiSlotHolderHasResult() {
        SlotHolder.AI ai = new SlotHolder.AI("AI: Easy");
        report(PLAYER_1, 1, VICTORY, 10);
        report(PLAYER_1, 2, DEFEAT, 0);

        assertThat(computeTeamResults(List.of(stats(HOLDER_1, TEAM_1, 1), stats(ai, TEAM_2, 2))),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.VICTORY, 10))),
                             new TeamResult(Map.of(ai, armyResult(TeamResult.Outcome.DEFEAT, 0))))));
    }

    @Test
    void repeatedReportFromSamePlayerReplacesPrevious() {
        report(PLAYER_1, 1, DEFEAT, 0);
        report(PLAYER_1, 1, VICTORY, 10);

        assertThat(computeTeamResults(ONE_VS_ONE),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.VICTORY, 10))),
                             new TeamResult(Map.of(HOLDER_2, UNKNOWN_RESULT)))));
    }

    @Test
    void repeatedReportsFromSamePlayerCountAsOneVote() {
        report(PLAYER_1, 1, VICTORY, 10);
        report(PLAYER_1, 1, VICTORY, 10);
        report(PLAYER_2, 1, DEFEAT, 10);

        assertThat(computeTeamResults(ONE_VS_ONE),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.UNKNOWN, 10))),
                             new TeamResult(Map.of(HOLDER_2, UNKNOWN_RESULT)))));
    }

    record Report(
            int reporter,
            int army,
            ResultDetails.Outcome outcome
    ) {}

    /// @param reports results reported for the [#ONE_VS_ONE]
    record FinishCase(
            String description,
            List<Report> reports,
            GameValidity expected
    ) {
        @Override
        public String toString() {
            return description;
        }
    }

    static final List<FinishCase> FINISH_CASES = List.of(
            new FinishCase("Agreed victory keeps launch validity",
                           List.of(new Report(PLAYER_1, 1, VICTORY), new Report(PLAYER_1, 2, DEFEAT),
                                   new Report(PLAYER_2, 1, VICTORY), new Report(PLAYER_2, 2, DEFEAT)),
                           GameValidity.VALID),
            new FinishCase("Agreed draw keeps launch validity",
                           List.of(new Report(PLAYER_1, 1, DRAW), new Report(PLAYER_1, 2, DRAW),
                                   new Report(PLAYER_2, 1, DRAW), new Report(PLAYER_2, 2, DRAW)),
                           GameValidity.VALID),
            new FinishCase("No results is unknown result", List.of(), GameValidity.UNKNOWN_RESULT),
            new FinishCase("Unreported army is unknown result", List.of(new Report(PLAYER_1, 1, VICTORY)),
                           GameValidity.UNKNOWN_RESULT),
            new FinishCase("Both teams declaring victory is unknown result",
                           List.of(new Report(PLAYER_1, 1, VICTORY), new Report(PLAYER_2, 2, VICTORY)),
                           GameValidity.UNKNOWN_RESULT),
            new FinishCase("Draw by one team only is unknown result",
                           List.of(new Report(PLAYER_1, 1, DRAW), new Report(PLAYER_2, 2, DEFEAT)),
                           GameValidity.UNKNOWN_RESULT),
            new FinishCase("Conflicting reports is unknown result",
                           List.of(new Report(PLAYER_1, 1, VICTORY), new Report(PLAYER_2, 1, DEFEAT),
                                   new Report(PLAYER_1, 2, DEFEAT), new Report(PLAYER_2, 2, DEFEAT)),
                           GameValidity.UNKNOWN_RESULT));

    @ParameterizedTest
    @FieldSource("FINISH_CASES")
    void finishedGameValidityFromResults(FinishCase finishCase) {
        finishCase.reports().forEach(report -> report(report.reporter(), report.army(), report.outcome(), 0));

        assertThat(computeFinishStats(0).validity(), is(finishCase.expected()));
    }

    @Test
    void finishStatsIncludeTeamResults() {
        reportAgreedVictory();

        assertThat(computeFinishStats(0), is(new GameFinishStats(GameValidity.VALID, Set.of(
                new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.VICTORY, 10))),
                new TeamResult(Map.of(HOLDER_2, armyResult(TeamResult.Outcome.DEFEAT, -10)))))));
    }

    @Test
    void desyncsAtLimitAreValid() {
        reportAgreedVictory();

        assertThat(computeFinishStats(GameResults.MAX_DESYNCS).validity(),
                   is(GameValidity.VALID));
    }

    @Test
    void tooManyDesyncsOverridesResults() {
        reportAgreedVictory();

        assertThat(computeFinishStats(GameResults.MAX_DESYNCS + 1).validity(),
                   is(GameValidity.TOO_MANY_DESYNCS));
    }

    @Test
    void tooManyDesyncsTakesPrecedenceOverUnknownResult() {
        assertThat(computeFinishStats(GameResults.MAX_DESYNCS + 1).validity(),
                   is(GameValidity.TOO_MANY_DESYNCS));
    }

    @Test
    void tooManyDesyncsStillComputesTeamResults() {
        reportAgreedVictory();

        assertThat(computeFinishStats(GameResults.MAX_DESYNCS + 1).teamResults(),
                   is(computeTeamResults(ONE_VS_ONE)));
    }

    @Test
    void reportsForArmyNotInGameAreIgnored() {
        report(PLAYER_1, 5, VICTORY, 10);

        assertThat(computeTeamResults(ONE_VS_ONE),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, UNKNOWN_RESULT)),
                             new TeamResult(Map.of(HOLDER_2, UNKNOWN_RESULT)))));
    }
}
