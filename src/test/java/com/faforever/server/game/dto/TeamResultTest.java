package com.faforever.server.game.dto;

import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.TeamResult;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

class TeamResultTest {

    /**
     * @param armyOutcomes the outcome of each army in the team
     * @param expected     the outcome expected for the team
     */
    record TeamOutcomeCase(
            List<TeamResult.Outcome> armyOutcomes,
            TeamResult.Outcome expected
    ) {}

    static final List<TeamOutcomeCase> TEAM_OUTCOMES = List.of(
            new TeamOutcomeCase(List.of(), TeamResult.Outcome.UNKNOWN),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.VICTORY), TeamResult.Outcome.VICTORY),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DEFEAT), TeamResult.Outcome.DEFEAT),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DRAW), TeamResult.Outcome.DRAW),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.UNKNOWN), TeamResult.Outcome.UNKNOWN),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.VICTORY, TeamResult.Outcome.DEFEAT),
                                TeamResult.Outcome.VICTORY),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.VICTORY, TeamResult.Outcome.DRAW),
                                TeamResult.Outcome.VICTORY),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.VICTORY, TeamResult.Outcome.UNKNOWN),
                                TeamResult.Outcome.VICTORY),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DRAW, TeamResult.Outcome.DEFEAT), TeamResult.Outcome.DRAW),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DRAW, TeamResult.Outcome.UNKNOWN),
                                TeamResult.Outcome.DRAW),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DEFEAT, TeamResult.Outcome.UNKNOWN),
                                TeamResult.Outcome.UNKNOWN),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.values()), TeamResult.Outcome.VICTORY),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.VICTORY, TeamResult.Outcome.VICTORY),
                                TeamResult.Outcome.VICTORY),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DEFEAT, TeamResult.Outcome.DEFEAT),
                                TeamResult.Outcome.DEFEAT),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DRAW, TeamResult.Outcome.DRAW), TeamResult.Outcome.DRAW),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.UNKNOWN, TeamResult.Outcome.UNKNOWN),
                                TeamResult.Outcome.UNKNOWN),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DEFEAT, TeamResult.Outcome.DEFEAT,
                                        TeamResult.Outcome.VICTORY), TeamResult.Outcome.VICTORY),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DEFEAT, TeamResult.Outcome.DEFEAT, TeamResult.Outcome.DRAW),
                                TeamResult.Outcome.DRAW),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DEFEAT, TeamResult.Outcome.DEFEAT,
                                        TeamResult.Outcome.UNKNOWN), TeamResult.Outcome.UNKNOWN),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.UNKNOWN, TeamResult.Outcome.UNKNOWN,
                                        TeamResult.Outcome.DRAW), TeamResult.Outcome.DRAW),
            new TeamOutcomeCase(List.of(TeamResult.Outcome.DRAW, TeamResult.Outcome.DRAW,
                                        TeamResult.Outcome.VICTORY), TeamResult.Outcome.VICTORY));

    @ParameterizedTest
    @FieldSource("TEAM_OUTCOMES")
    void outcomeComputedFromArmyOutcomes(TeamOutcomeCase teamOutcomeCase) {
        List<TeamResult.Outcome> armyOutcomes = teamOutcomeCase.armyOutcomes();
        Map<SlotHolder.Occupied, TeamResult.ArmyResult> armyResults = IntStream.range(0, armyOutcomes.size())
                                                                               .boxed()
                                                                               .collect(Collectors.toMap(
                                                                                       SlotHolder.Player::new,
                                                                                       index -> new TeamResult.ArmyResult(
                                                                                               armyOutcomes.get(index),
                                                                                               0)));

        assertThat(new TeamResult(armyResults).outcome(), is(teamOutcomeCase.expected()));
    }
}
