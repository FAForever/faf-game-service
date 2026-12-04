package com.faforever.server.game;

import com.faforever.server.game.dto.GamePlayerStats;
import com.faforever.server.game.dto.SlotHolder;
import com.faforever.server.game.dto.TeamResult;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.dto.ResultDetails;
import jakarta.enterprise.context.Dependent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@Dependent
@RequiredArgsConstructor
class GameResultsHandler {

    private static final TeamResult.ArmyResult UNKNOWN_OUTCOME = new TeamResult.ArmyResult(
            TeamResult.Outcome.UNKNOWN, 0);
    private final Map<Integer, Map<Integer, ResultDetails>> reportedArmyResults = new ConcurrentHashMap<>();

    void handleGameResults(int playerId, GPGMessage.GameResult gameResult) {
        reportedArmyResults.computeIfAbsent(gameResult.army(), _ -> new ConcurrentHashMap<>())
                           .put(playerId, gameResult.result());
    }

    Set<TeamResult> computeTeamOutcomes(Collection<GamePlayerStats> gamePlayerStats) {
        Map<SlotHolder.Occupied, Integer> slotHolderArmyMap = new HashMap<>();
        Map<Integer, Set<SlotHolder.Occupied>> teamSlotHolderMap = new HashMap<>();
        gamePlayerStats.forEach(gamePlayerStat -> {
            int armyIndex = gamePlayerStat.armyIndex();
            SlotHolder.Occupied slotHolder = gamePlayerStat.slotHolder();
            slotHolderArmyMap.put(slotHolder, armyIndex);
            teamSlotHolderMap.computeIfAbsent(gamePlayerStat.teamIndex(), _ -> new HashSet<>()).add(slotHolder);
        });

        Map<Integer, TeamResult.ArmyResult> armyOutcomeMap = reportedArmyResults.entrySet()
                                                                                .stream()
                                                                                .map(entry -> Map.entry(entry.getKey(),
                                                                                                        computeArmyOutcome(
                                                                                                                entry.getValue()
                                                                                                                     .values())))
                                                                                .collect(Collectors.toMap(
                                                                                        Map.Entry::getKey,
                                                                                        Map.Entry::getValue));

        Set<TeamResult> teamResults = new HashSet<>();
        teamSlotHolderMap.forEach((teamIndex, slotHolders) -> {
            if (teamIndex == GameSettingsHandler.FFA_TEAM) {
                slotHolders.forEach(slotHolder -> {
                    Integer armyIndex = slotHolderArmyMap.get(slotHolder);
                    TeamResult.ArmyResult armyResult = armyOutcomeMap.getOrDefault(armyIndex, UNKNOWN_OUTCOME);
                    TeamResult.Outcome teamOutcome = computeTeamOutcome(Set.of(armyResult.outcome()));
                    teamResults.add(new TeamResult(teamOutcome, Map.of(slotHolder, armyResult)));
                });
            } else {
                Map<SlotHolder.Occupied, TeamResult.ArmyResult> armyOutcomes = new HashMap<>();
                for (SlotHolder.Occupied occupied : slotHolders) {
                    Integer armyIndex = slotHolderArmyMap.get(occupied);
                    armyOutcomes.put(occupied, armyOutcomeMap.getOrDefault(armyIndex, UNKNOWN_OUTCOME));
                }

                TeamResult.Outcome teamOutcome = computeTeamOutcome(
                        armyOutcomes.values().stream().map(TeamResult.ArmyResult::outcome).collect(Collectors.toSet()));
                teamResults.add(new TeamResult(teamOutcome, armyOutcomes));
            }
        });

        return teamResults;
    }

    private TeamResult.ArmyResult computeArmyOutcome(Collection<ResultDetails> resultDetails) {
        if (resultDetails.isEmpty()) {
            return UNKNOWN_OUTCOME;
        }

        Map<Integer, Integer> scoreVotes = new HashMap<>();
        Map<ResultDetails.Outcome, Integer> outcomeVotes = new HashMap<>();
        for (ResultDetails resultDetail : resultDetails) {
            scoreVotes.merge(resultDetail.score(), 1, Integer::sum);
            outcomeVotes.merge(resultDetail.outcome(), 1, Integer::sum);
        }

        int score = scoreVotes.entrySet()
                              .stream()
                              .max(Map.Entry.<Integer, Integer>comparingByValue()
                                            .thenComparing(Map.Entry.comparingByKey()))
                              .map(Map.Entry::getKey)
                              .orElse(0);

        List<Map.Entry<ResultDetails.Outcome, Integer>> sortedOutcomeVotes = outcomeVotes.entrySet()
                                                                                         .stream()
                                                                                         .sorted(Map.Entry.<ResultDetails.Outcome, Integer>comparingByValue()
                                                                                                          .reversed())
                                                                                         .toList();

        Map.Entry<ResultDetails.Outcome, Integer> topVoted = sortedOutcomeVotes.getFirst();
        TeamResult.Outcome armyOutcome;
        if (sortedOutcomeVotes.size() == 1) {
            armyOutcome = convertToOutcomeResult(topVoted.getKey());
        } else {
            Map.Entry<ResultDetails.Outcome, Integer> nextVoted = sortedOutcomeVotes.get(1);
            int topVotes = topVoted.getValue();
            int nextVotes = nextVoted.getValue();
            if ((topVotes > 1 && nextVotes <= 1) || topVotes >= nextVotes + 3) {
                armyOutcome = convertToOutcomeResult(topVoted.getKey());
            } else {
                armyOutcome = TeamResult.Outcome.UNKNOWN;
            }
        }

        return new TeamResult.ArmyResult(armyOutcome, score);
    }

    private TeamResult.Outcome computeTeamOutcome(Set<TeamResult.Outcome> armyOutcomes) {
        if (armyOutcomes.isEmpty()) {
            return TeamResult.Outcome.UNKNOWN;
        }

        if (armyOutcomes.contains(TeamResult.Outcome.VICTORY)) {
            return TeamResult.Outcome.VICTORY;
        }

        if (armyOutcomes.contains(TeamResult.Outcome.DRAW)) {
            return TeamResult.Outcome.DRAW;
        }

        if (armyOutcomes.contains(TeamResult.Outcome.UNKNOWN)) {
            return TeamResult.Outcome.UNKNOWN;
        }

        return TeamResult.Outcome.DEFEAT;
    }

    private TeamResult.Outcome convertToOutcomeResult(ResultDetails.Outcome outcome) {
        return switch (outcome) {
            case ResultDetails.Outcome.Known.VICTORY -> TeamResult.Outcome.VICTORY;
            case ResultDetails.Outcome.Known.DEFEAT -> TeamResult.Outcome.DEFEAT;
            case ResultDetails.Outcome.Known.DRAW, ResultDetails.Outcome.Known.MUTUAL_DRAW -> TeamResult.Outcome.DRAW;
            case ResultDetails.Outcome.Unknown _ -> TeamResult.Outcome.UNKNOWN;
        };
    }

}
