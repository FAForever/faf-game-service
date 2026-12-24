package com.faforever.server.game.instance;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameOperationResult;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.ResultDetails;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import java.time.Duration;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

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

    static final TeamResult.ArmyResult UNKNOWN_ARMY_RESULT = new TeamResult.ArmyResult(TeamResult.Outcome.UNKNOWN, 0);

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
        gameResults.recordDesyncReporter(PLAYER_1);

        GameResults restored = new GameResults();
        restored.restore(gameResults.snapshot());

        assertThat(Set.copyOf(restored.snapshot().reportedResults()),
                   is(Set.copyOf(gameResults.snapshot().reportedResults())));
        assertThat(restored.snapshot().desyncs(), is(1L));
        assertThat(restored.recordDesyncReporter(PLAYER_1), is(false));
        assertThat(restored.recordDesyncReporter(PLAYER_2), is(true));
        assertThat(restored.computeOutcomeStatsNonCoop(GameValidity.VALID, ONE_VS_ONE, null),
                   is(gameResults.computeOutcomeStatsNonCoop(GameValidity.VALID, ONE_VS_ONE, null)));
    }

    @Test
    void testRestoreFromSnapshotWithTooManyDesyncs() {
        for (int i = 0; i <= GameResults.MAX_DESYNCS; i++) {
            gameResults.recordDesync();
        }

        GameResults restored = new GameResults();
        restored.restore(gameResults.snapshot());

        assertThat(restored.computeOutcomeStatsNonCoop(GameValidity.VALID, ONE_VS_ONE, null).validity(),
                   is(GameValidity.TOO_MANY_DESYNCS));
    }

    private GameOutcomeStats.NonCoop computeOutcomeStats(long desyncs) {
        for (long i = 0; i < desyncs; i++) {
            gameResults.recordDesync();
        }
        return gameResults.computeOutcomeStatsNonCoop(GameValidity.VALID, ONE_VS_ONE, null);
    }

    private Set<TeamResult> computeTeamResults(Collection<GamePlayerStats> playerStats) {
        return gameResults.computeOutcomeStatsNonCoop(GameValidity.VALID, playerStats, null).teamResults();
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
            new ArmyVoteCase("No votes is unknown", List.of(), UNKNOWN_ARMY_RESULT));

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
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, UNKNOWN_ARMY_RESULT)),
                             new TeamResult(Map.of(HOLDER_2, UNKNOWN_ARMY_RESULT)))));
    }

    @Test
    void teamWithNoReportsIsUnknown() {
        List<GamePlayerStats> team = List.of(stats(HOLDER_1, TEAM_1, 1), stats(HOLDER_2, TEAM_1, 2));

        assertThat(computeTeamResults(team),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, UNKNOWN_ARMY_RESULT, HOLDER_2, UNKNOWN_ARMY_RESULT)))));
    }

    @Test
    void unreportedTeamMemberIsUnknown() {
        List<GamePlayerStats> team = List.of(stats(HOLDER_1, TEAM_1, 1), stats(HOLDER_2, TEAM_1, 2));
        report(PLAYER_1, 1, DEFEAT, 3);

        assertThat(computeTeamResults(team), is(Set.of(
                new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.DEFEAT, 3), HOLDER_2,
                                      UNKNOWN_ARMY_RESULT)))));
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
                             new TeamResult(Map.of(HOLDER_3, UNKNOWN_ARMY_RESULT)))));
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
                             new TeamResult(Map.of(HOLDER_2, UNKNOWN_ARMY_RESULT)))));
    }

    @Test
    void repeatedReportsFromSamePlayerCountAsOneVote() {
        report(PLAYER_1, 1, VICTORY, 10);
        report(PLAYER_1, 1, VICTORY, 10);
        report(PLAYER_2, 1, DEFEAT, 10);

        assertThat(computeTeamResults(ONE_VS_ONE),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.UNKNOWN, 10))),
                             new TeamResult(Map.of(HOLDER_2, UNKNOWN_ARMY_RESULT)))));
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
            new FinishCase("No results keeps launch validity", List.of(), GameValidity.VALID),
            new FinishCase("Unreported army with victory keeps launch validity",
                           List.of(new Report(PLAYER_1, 1, VICTORY)),
                           GameValidity.VALID),
            new FinishCase("Unreported army with only defeat keeps launch validity",
                           List.of(new Report(PLAYER_1, 1, DEFEAT)),
                           GameValidity.VALID),
            new FinishCase("Unreported army with only draw keeps launch validity",
                           List.of(new Report(PLAYER_1, 1, DRAW)),
                           GameValidity.VALID),
            new FinishCase("Both teams declaring victory keeps launch validity",
                           List.of(new Report(PLAYER_1, 1, VICTORY), new Report(PLAYER_2, 2, VICTORY)),
                           GameValidity.VALID),
            new FinishCase("Draw by one team only keeps launch validity",
                           List.of(new Report(PLAYER_1, 1, DRAW), new Report(PLAYER_2, 2, DEFEAT)),
                           GameValidity.VALID),
            new FinishCase("Conflicting reports keep launch validity",
                           List.of(new Report(PLAYER_1, 1, VICTORY), new Report(PLAYER_2, 1, DEFEAT),
                                   new Report(PLAYER_1, 2, DEFEAT), new Report(PLAYER_2, 2, DEFEAT)),
                           GameValidity.VALID));

    /// The reported results never change the validity: the rating service decides whether they are usable.
    @ParameterizedTest
    @FieldSource("FINISH_CASES")
    void reportedResultsDoNotAffectValidity(FinishCase finishCase) {
        finishCase.reports().forEach(report -> report(report.reporter(), report.army(), report.outcome(), 0));

        assertThat(computeOutcomeStats(0).validity(), is(finishCase.expected()));
    }

    @Test
    void finishStatsIncludeTeamResults() {
        reportAgreedVictory();

        assertThat(computeOutcomeStats(0), is(new GameOutcomeStats.NonCoop(GameValidity.VALID, Set.of(
                new TeamResult(Map.of(HOLDER_1, armyResult(TeamResult.Outcome.VICTORY, 10))),
                new TeamResult(Map.of(HOLDER_2, armyResult(TeamResult.Outcome.DEFEAT, -10)))))));
    }

    @Test
    void desyncsAtLimitAreValid() {
        reportAgreedVictory();

        assertThat(computeOutcomeStats(GameResults.MAX_DESYNCS).validity(),
                   is(GameValidity.VALID));
    }

    @Test
    void tooManyDesyncsOverridesResults() {
        reportAgreedVictory();

        assertThat(computeOutcomeStats(GameResults.MAX_DESYNCS + 1).validity(),
                   is(GameValidity.TOO_MANY_DESYNCS));
    }

    @Test
    void tooManyDesyncsWithoutResults() {
        assertThat(computeOutcomeStats(GameResults.MAX_DESYNCS + 1).validity(),
                   is(GameValidity.TOO_MANY_DESYNCS));
    }

    @Test
    void tooManyDesyncsStillComputesTeamResults() {
        reportAgreedVictory();

        assertThat(computeOutcomeStats(GameResults.MAX_DESYNCS + 1).teamResults(),
                   is(computeTeamResults(ONE_VS_ONE)));
    }

    /// A [#ONE_VS_ONE] has two players, so it must last two minutes.
    private GameValidity validityAfter(Duration duration) {
        return gameResults.computeOutcomeStatsNonCoop(GameValidity.VALID, ONE_VS_ONE, duration).validity();
    }

    @Test
    void gameShorterThanAMinutePerPlayerIsTooShort() {
        reportAgreedVictory();

        assertThat(validityAfter(Duration.ofMinutes(2).minusSeconds(1)), is(GameValidity.TOO_SHORT));
    }

    @Test
    void gameLastingAMinutePerPlayerIsValid() {
        reportAgreedVictory();

        assertThat(validityAfter(Duration.ofMinutes(2)), is(GameValidity.VALID));
    }

    @Test
    void gameWithoutDurationIsNeverTooShort() {
        reportAgreedVictory();

        assertThat(gameResults.computeOutcomeStatsNonCoop(GameValidity.VALID, ONE_VS_ONE, null).validity(),
                   is(GameValidity.VALID));
    }

    @Test
    void enforcedRatingKeepsShortGameValid() {
        reportAgreedVictory();
        gameResults.enforceRating();

        assertThat(validityAfter(Duration.ZERO), is(GameValidity.VALID));
    }

    @Test
    void enforcedRatingIsInSnapshot() {
        assertThat(gameResults.snapshot().ratingEnforced(), is(false));

        gameResults.enforceRating();

        assertThat(gameResults.snapshot().ratingEnforced(), is(true));
    }

    @Test
    void enforcedRatingIsRestored() {
        reportAgreedVictory();
        gameResults.enforceRating();

        GameResults restored = new GameResults();
        restored.restore(gameResults.snapshot());

        assertThat(restored.computeOutcomeStatsNonCoop(GameValidity.VALID, ONE_VS_ONE, Duration.ZERO).validity(),
                   is(GameValidity.VALID));
    }

    @Test
    void aisDoNotCountTowardsTheMinimumDuration() {
        List<GamePlayerStats> withAi = List.of(stats(HOLDER_1, TEAM_1, 1), stats(HOLDER_2, TEAM_2, 2),
                                               stats(new SlotHolder.AI("AI: Rufus"), TEAM_2, 3));
        reportAgreedVictory();
        report(PLAYER_1, 3, DEFEAT, -10);

        assertThat(gameResults.computeOutcomeStatsNonCoop(GameValidity.VALID, withAi, Duration.ofMinutes(2))
                              .validity(), is(GameValidity.VALID));
    }

    @Test
    void tooManyDesyncsTakesPrecedenceOverTooShort() {
        reportAgreedVictory();
        for (int i = 0; i <= GameResults.MAX_DESYNCS; i++) {
            gameResults.recordDesync();
        }

        assertThat(validityAfter(Duration.ZERO), is(GameValidity.TOO_MANY_DESYNCS));
    }

    @Test
    void tooShortWithoutResults() {
        assertThat(validityAfter(Duration.ZERO), is(GameValidity.TOO_SHORT));
    }

    @ParameterizedTest
    @FieldSource("INVALID_LAUNCH_VALIDITIES")
    void invalidLaunchValidityTakesPrecedenceOverTooShort(GameValidity launchValidity) {
        reportAgreedVictory();

        assertThat(gameResults.computeOutcomeStatsNonCoop(launchValidity, ONE_VS_ONE, Duration.ZERO).validity(),
                   is(launchValidity));
    }

    @Test
    void reportsForArmyNotInGameAreIgnored() {
        report(PLAYER_1, 5, VICTORY, 10);

        assertThat(computeTeamResults(ONE_VS_ONE),
                   is(Set.of(new TeamResult(Map.of(HOLDER_1, UNKNOWN_ARMY_RESULT)),
                             new TeamResult(Map.of(HOLDER_2, UNKNOWN_ARMY_RESULT)))));
    }

    static final List<GameValidity> INVALID_LAUNCH_VALIDITIES = List.of(GameValidity.UNEVEN_TEAMS_NOT_RANKED,
                                                                        GameValidity.BAD_MAP,
                                                                        GameValidity.HAS_AI_PLAYERS,
                                                                        GameValidity.HOST_SET_UNRANKED);

    @ParameterizedTest
    @FieldSource("INVALID_LAUNCH_VALIDITIES")
    void invalidLaunchValidityIsKept(GameValidity launchValidity) {
        reportAgreedVictory();

        assertThat(gameResults.computeOutcomeStatsNonCoop(launchValidity, ONE_VS_ONE, null).validity(),
                   is(launchValidity));
    }

    @ParameterizedTest
    @FieldSource("INVALID_LAUNCH_VALIDITIES")
    void invalidLaunchValidityTakesPrecedenceOverTooManyDesyncsAndUnknownResult(GameValidity launchValidity) {
        for (int i = 0; i <= GameResults.MAX_DESYNCS; i++) {
            gameResults.recordDesync();
        }

        assertThat(gameResults.computeOutcomeStatsNonCoop(launchValidity, ONE_VS_ONE, null).validity(),
                   is(launchValidity));
    }

    @Test
    void invalidLaunchValidityStillComputesTeamResults() {
        reportAgreedVictory();

        assertThat(gameResults.computeOutcomeStatsNonCoop(GameValidity.BAD_MAP, ONE_VS_ONE, null).teamResults(),
                   is(computeTeamResults(ONE_VS_ONE)));
    }

    // Coop outcomes

    static final String COOP_MAP = "scca_coop_e01.v0001";
    static final LocalTime COMPLETION_TIME = LocalTime.of(0, 42, 17);

    private void reportOperation(int playerId, boolean primary, boolean secondary, LocalTime time) {
        gameResults.handleOperationComplete(playerId, new GPGMessage.OperationComplete(primary, secondary, time));
    }

    private GameOutcomeStats.Coop computeCoopOutcome(GameValidity launchValidity) {
        return gameResults.computeOutcomeStatsCoop(launchValidity, COOP_MAP, 2);
    }

    @Test
    void completedOperationIsCoopNotRankedWithResult() {
        reportOperation(PLAYER_1, true, false, COMPLETION_TIME);

        assertThat(computeCoopOutcome(GameValidity.COOP_NOT_RANKED),
                   is(new GameOutcomeStats.Coop(GameValidity.COOP_NOT_RANKED, COOP_MAP, 2,
                                                new GameOperationResult(true, false, COMPLETION_TIME))));
    }

    @Test
    void failedPrimaryObjectiveIsStillCoopNotRanked() {
        reportOperation(PLAYER_1, false, false, COMPLETION_TIME);

        assertThat(computeCoopOutcome(GameValidity.COOP_NOT_RANKED),
                   is(new GameOutcomeStats.Coop(GameValidity.COOP_NOT_RANKED, COOP_MAP, 2,
                                                new GameOperationResult(false, false, COMPLETION_TIME))));
    }

    @Test
    void operationWithoutReportIsCoopNotRankedWithoutResult() {
        assertThat(computeCoopOutcome(GameValidity.COOP_NOT_RANKED),
                   is(new GameOutcomeStats.Coop(GameValidity.COOP_NOT_RANKED, COOP_MAP, 2, null)));
    }

    @Test
    void repeatedOperationReportFromSamePlayerReplacesPrevious() {
        reportOperation(PLAYER_1, false, false, COMPLETION_TIME);
        reportOperation(PLAYER_1, true, true, COMPLETION_TIME.plusMinutes(1));

        assertThat(computeCoopOutcome(GameValidity.COOP_NOT_RANKED).operationResult(),
                   is(new GameOperationResult(true, true, COMPLETION_TIME.plusMinutes(1))));
    }

    @Test
    void operationDesyncsAtLimitAreCoopNotRanked() {
        reportOperation(PLAYER_1, true, false, COMPLETION_TIME);
        for (int i = 0; i < GameResults.MAX_DESYNCS; i++) {
            gameResults.recordDesync();
        }

        assertThat(computeCoopOutcome(GameValidity.COOP_NOT_RANKED).validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    @Test
    void operationWithTooManyDesyncsIsTooManyDesyncs() {
        reportOperation(PLAYER_1, true, false, COMPLETION_TIME);
        for (int i = 0; i <= GameResults.MAX_DESYNCS; i++) {
            gameResults.recordDesync();
        }

        assertThat(computeCoopOutcome(GameValidity.COOP_NOT_RANKED),
                   is(new GameOutcomeStats.Coop(GameValidity.TOO_MANY_DESYNCS, COOP_MAP, 2,
                                                new GameOperationResult(true, false, COMPLETION_TIME))));
    }

    @Test
    void tooManyDesyncsTakesPrecedenceOverMissingOperationReport() {
        for (int i = 0; i <= GameResults.MAX_DESYNCS; i++) {
            gameResults.recordDesync();
        }

        assertThat(computeCoopOutcome(GameValidity.COOP_NOT_RANKED).validity(), is(GameValidity.TOO_MANY_DESYNCS));
    }

    static final List<GameValidity> INVALID_COOP_LAUNCH_VALIDITIES = List.of(GameValidity.WRONG_VICTORY_CONDITION,
                                                                             GameValidity.SPAWN_NOT_FIXED,
                                                                             GameValidity.CIVILIANS_REVEALED,
                                                                             GameValidity.WRONG_DIFFICULTY,
                                                                             GameValidity.EXPANSION_DISABLED,
                                                                             GameValidity.CHEATS_ENABLED,
                                                                             GameValidity.HAS_AI_PLAYERS);

    @ParameterizedTest
    @FieldSource("INVALID_COOP_LAUNCH_VALIDITIES")
    void invalidCoopLaunchValidityIsKept(GameValidity launchValidity) {
        reportOperation(PLAYER_1, true, false, COMPLETION_TIME);

        assertThat(computeCoopOutcome(launchValidity),
                   is(new GameOutcomeStats.Coop(launchValidity, COOP_MAP, 2,
                                                new GameOperationResult(true, false, COMPLETION_TIME))));
    }

    @ParameterizedTest
    @FieldSource("INVALID_COOP_LAUNCH_VALIDITIES")
    void invalidCoopLaunchValidityTakesPrecedenceOverTooManyDesyncsAndMissingReport(GameValidity launchValidity) {
        for (int i = 0; i <= GameResults.MAX_DESYNCS; i++) {
            gameResults.recordDesync();
        }

        assertThat(computeCoopOutcome(launchValidity).validity(), is(launchValidity));
    }

    @Test
    void gameResultsDoNotAffectCoopOutcome() {
        reportOperation(PLAYER_1, true, false, COMPLETION_TIME);
        report(PLAYER_1, 1, DEFEAT, 0);
        report(PLAYER_2, 1, VICTORY, 0);

        assertThat(computeCoopOutcome(GameValidity.COOP_NOT_RANKED).validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    // JsonStats

    static final GamePlayerStats PLAYER_1_STATS = ONE_VS_ONE.getFirst();
    static final GamePlayerStats PLAYER_2_STATS = ONE_VS_ONE.getLast();
    static final Map<GamePlayerStats, String> ARMY_NAMES = Map.of(PLAYER_1_STATS, "host", PLAYER_2_STATS, "joiner");

    private static JsonStatsPayload.ArmyStats armyStats(String name, @Nullable Integer lastUpdateTick, int score) {
        return new JsonStatsPayload.ArmyStats(name, JsonStatsPayload.BrainType.Known.HUMAN, Faction.UEF, null,
                                              new JsonStatsPayload.General(score, lastUpdateTick, null, null, null,
                                                                           null, null),
                                              Map.of(), null,
                                              new JsonStatsPayload.Resources(null, null, null, null, null));
    }

    @Test
    void noJsonStatsHaveNoArmyStats() {
        assertThat(gameResults.computeArmyStats(ARMY_NAMES), is(Map.of()));
    }

    @Test
    void jsonStatsAreMatchedToArmiesByName() {
        JsonStatsPayload.ArmyStats hostStats = armyStats("host", 100, 10);
        JsonStatsPayload.ArmyStats joinerStats = armyStats("joiner", 100, 5);

        gameResults.handleJsonStats(PLAYER_1, List.of(hostStats, joinerStats));

        assertThat(gameResults.computeArmyStats(ARMY_NAMES),
                   is(Map.of(PLAYER_1_STATS, hostStats, PLAYER_2_STATS, joinerStats)));
    }

    @Test
    void armyWithoutJsonStatsIsLeftOut() {
        JsonStatsPayload.ArmyStats hostStats = armyStats("host", 100, 10);

        gameResults.handleJsonStats(PLAYER_1, List.of(hostStats));

        assertThat(gameResults.computeArmyStats(ARMY_NAMES), is(Map.of(PLAYER_1_STATS, hostStats)));
    }

    @Test
    void jsonStatsForArmyNotInGameAreIgnored() {
        gameResults.handleJsonStats(PLAYER_1, List.of(armyStats("someone else", 100, 10)));

        assertThat(gameResults.computeArmyStats(ARMY_NAMES), is(Map.of()));
    }

    /// The game leaves a null where a civilian army sits between two players.
    @Test
    void nullArmiesInJsonStatsAreIgnored() {
        JsonStatsPayload.ArmyStats hostStats = armyStats("host", 100, 10);
        JsonStatsPayload.ArmyStats joinerStats = armyStats("joiner", 100, 5);

        gameResults.handleJsonStats(PLAYER_1, Arrays.asList(hostStats, null, joinerStats));

        assertThat(gameResults.computeArmyStats(ARMY_NAMES),
                   is(Map.of(PLAYER_1_STATS, hostStats, PLAYER_2_STATS, joinerStats)));
    }

    @Test
    void latestReportedJsonStatsAreUsed() {
        JsonStatsPayload.ArmyStats earlier = armyStats("host", 100, 10);
        JsonStatsPayload.ArmyStats later = armyStats("host", 200, 20);

        gameResults.handleJsonStats(PLAYER_1, List.of(later));
        gameResults.handleJsonStats(PLAYER_2, List.of(earlier));

        assertThat(gameResults.computeArmyStats(ARMY_NAMES), is(Map.of(PLAYER_1_STATS, later)));
    }

    @Test
    void jsonStatsWithoutUpdateTickLoseToStatsWithOne() {
        JsonStatsPayload.ArmyStats withoutTick = armyStats("host", null, 10);
        JsonStatsPayload.ArmyStats withTick = armyStats("host", 1, 20);

        gameResults.handleJsonStats(PLAYER_1, List.of(withoutTick));
        gameResults.handleJsonStats(PLAYER_2, List.of(withTick));

        assertThat(gameResults.computeArmyStats(ARMY_NAMES), is(Map.of(PLAYER_1_STATS, withTick)));
    }

    @Test
    void repeatedJsonStatsFromSamePlayerReplacePrevious() {
        JsonStatsPayload.ArmyStats first = armyStats("host", 200, 10);
        JsonStatsPayload.ArmyStats second = armyStats("host", 100, 20);

        gameResults.handleJsonStats(PLAYER_1, List.of(first));
        gameResults.handleJsonStats(PLAYER_1, List.of(second));

        assertThat(gameResults.computeArmyStats(ARMY_NAMES), is(Map.of(PLAYER_1_STATS, second)));
    }

    @Test
    void aiArmyStatsAreMatchedByAiName() {
        GamePlayerStats aiStats = stats(new SlotHolder.AI("AI: Rufus"), TEAM_2, 2);
        JsonStatsPayload.ArmyStats rufusStats = armyStats("AI: Rufus", 100, 7);

        gameResults.handleJsonStats(PLAYER_1, List.of(rufusStats));

        assertThat(gameResults.computeArmyStats(Map.of(aiStats, "AI: Rufus")), is(Map.of(aiStats, rufusStats)));
    }

    @Test
    void testRestoreKeepsJsonStatsAndOperations() {
        gameResults.handleJsonStats(PLAYER_1, List.of(armyStats("host", 100, 10), armyStats("joiner", 100, 5)));
        gameResults.handleJsonStats(PLAYER_2, List.of(armyStats("host", 200, 11)));
        reportOperation(PLAYER_1, true, true, COMPLETION_TIME);
        reportOperation(PLAYER_2, true, true, COMPLETION_TIME);

        GameResults restored = new GameResults();
        restored.restore(gameResults.snapshot());

        GameSnapshot.Results restoredSnapshot = restored.snapshot();
        GameSnapshot.Results originalSnapshot = gameResults.snapshot();
        assertThat(Set.copyOf(restoredSnapshot.reportedStats()), is(Set.copyOf(originalSnapshot.reportedStats())));
        assertThat(Set.copyOf(restoredSnapshot.reportedOperations()),
                   is(Set.copyOf(originalSnapshot.reportedOperations())));
        assertThat(restored.computeArmyStats(ARMY_NAMES), is(gameResults.computeArmyStats(ARMY_NAMES)));
        assertThat(restored.computeOutcomeStatsCoop(GameValidity.COOP_NOT_RANKED, COOP_MAP, 2),
                   is(gameResults.computeOutcomeStatsCoop(GameValidity.COOP_NOT_RANKED, COOP_MAP, 2)));
    }

    @Test
    void testRestoreReplacesJsonStatsAndOperations() {
        GameResults restored = new GameResults();
        restored.handleJsonStats(PLAYER_1, List.of(armyStats("host", 100, 10)));
        restored.handleOperationComplete(PLAYER_1, new GPGMessage.OperationComplete(true, true, COMPLETION_TIME));

        restored.restore(gameResults.snapshot());

        assertThat(restored.computeArmyStats(ARMY_NAMES), is(Map.of()));
        assertThat(restored.computeOutcomeStatsCoop(GameValidity.COOP_NOT_RANKED, COOP_MAP, 2).operationResult(),
                   is(nullValue()));
    }

    @Test
    void snapshotRecordsJsonStatsAndOperationsPerReporter() {
        JsonStatsPayload.ArmyStats hostStats = armyStats("host", 100, 10);
        gameResults.handleJsonStats(PLAYER_2, List.of(hostStats));
        reportOperation(PLAYER_1, true, false, COMPLETION_TIME);

        GameSnapshot.Results snapshot = gameResults.snapshot();

        assertThat(snapshot.reportedStats(), is(List.of(new GameSnapshot.ReportedStats("host", PLAYER_2, hostStats))));
        assertThat(snapshot.reportedOperations(), is(List.of(new GameSnapshot.ReportedOperation(
                PLAYER_1, new GameOperationResult(true, false, COMPLETION_TIME)))));
    }
}
