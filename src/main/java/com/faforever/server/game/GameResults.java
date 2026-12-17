package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.dto.ResultDetails;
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
import java.util.stream.Gatherer;

@Slf4j
@RequiredArgsConstructor
class GameResults {

    static final int MAX_DESYNCS = 20;

    private static final TeamResult.ArmyResult UNKNOWN_OUTCOME = new TeamResult.ArmyResult(TeamResult.Outcome.UNKNOWN,
                                                                                           0);
    /// Groups players by team, emitting each FFA player as its own team as soon as it is seen and every other team
    /// once all players have been seen.
    private static final Gatherer<GamePlayerStats, HashMap<Integer, Collection<GamePlayerStats>>, Collection<GamePlayerStats>> BY_TEAM = Gatherer.ofSequential(
            HashMap::new, Gatherer.Integrator.ofGreedy((nonFfaTeams, stats, downstream) -> {
                if (stats.teamIndex() == GameSettings.FFA_TEAM) {
                    return downstream.push(Set.of(stats));
                }
                nonFfaTeams.computeIfAbsent(stats.teamIndex(), _ -> new HashSet<>()).add(stats);
                return true;
            }), (teams, downstream) -> teams.values().forEach(downstream::push));

    private final Map<Integer, Map<Integer, ResultDetails>> reportedArmyResults = new ConcurrentHashMap<>();
    private long desyncs;

    /// More than [#MAX_DESYNCS] desyncs make the finished game invalid.
    void recordDesync() {
        desyncs++;
    }

    void handleGameResults(int playerId, GPGMessage.GameResult gameResult) {
        LOG.info("Player {} reported {} for army {}", playerId, gameResult.result(), gameResult.army());
        ResultDetails previousResultDetails = reportedArmyResults.computeIfAbsent(gameResult.army(),
                                                                                  _ -> new ConcurrentHashMap<>())
                                                                 .put(playerId, gameResult.result());
        if (previousResultDetails != null) {
            LOG.warn("Player {} reported duplicate result given for army {}", playerId, gameResult.army());
        }
    }

    GameSnapshot.Results snapshot() {
        List<GameSnapshot.ReportedResult> reported = reportedArmyResults.entrySet().stream().flatMap(
                army -> army.getValue().entrySet().stream().map(report -> {
                    ResultDetails result = report.getValue();
                    return new GameSnapshot.ReportedResult(army.getKey(), report.getKey(),
                                                           outcomeName(result.outcome()), result.score(),
                                                           result.metadata());
                })).toList();
        return new GameSnapshot.Results(desyncs, reported);
    }

    /// Replaces the reported results and desyncs with the ones in `results`, from [#snapshot].
    void restore(GameSnapshot.Results results) {
        desyncs = results.desyncs();
        reportedArmyResults.clear();
        results.reported()
               .forEach(report -> reportedArmyResults.computeIfAbsent(report.army(), _ -> new ConcurrentHashMap<>())
                                                     .put(report.playerId(), new ResultDetails(
                                                             ResultDetails.Outcome.of(report.outcome()),
                                                             report.score(), report.metadata())));
    }

    /// The outcome as the game sends it, which [ResultDetails.Outcome#of] parses back to the same outcome.
    private static String outcomeName(ResultDetails.Outcome outcome) {
        return switch (outcome) {
            case ResultDetails.Outcome.Known known -> known.name();
            case ResultDetails.Outcome.Unknown(String value) -> value;
        };
    }

    /// The game is valid unless it had more than [#MAX_DESYNCS] desyncs or the team results do not agree on a single
    /// outcome.
    GameFinishStats computeFinishStats(Collection<GamePlayerStats> gamePlayerStats) {
        Set<TeamResult> teamResults = gamePlayerStats
                .stream()
                .gather(BY_TEAM)
                .map(this::computeTeamResult)
                .collect(Collectors.toSet());
        return new GameFinishStats(computeValidity(desyncs, teamResults), teamResults);
    }

    private static GameValidity computeValidity(long desyncs,
                                                Set<TeamResult> teamResults) {
        Map<TeamResult.Outcome, Set<TeamResult>> teamsByOutcome = teamResults.stream()
                                                                             .collect(Collectors.groupingBy(
                                                                                     TeamResult::outcome,
                                                                                     Collectors.toSet()));

        if (desyncs > MAX_DESYNCS) {
            LOG.warn("Too many desyncs: {}", desyncs);
            return GameValidity.TOO_MANY_DESYNCS;
        } else if (teamsByOutcome.containsKey(TeamResult.Outcome.UNKNOWN)) {
            LOG.warn("Unknown result for team");
            return GameValidity.UNKNOWN_RESULT;
        } else if (teamsByOutcome.getOrDefault(TeamResult.Outcome.VICTORY, Set.of()).size() > 1) {
            LOG.warn("More than one team declares victory");
            return GameValidity.UNKNOWN_RESULT;
        } else if (teamsByOutcome.containsKey(TeamResult.Outcome.DRAW) && teamsByOutcome.size() > 1) {
            LOG.warn("Not all teams declare draw");
            return GameValidity.UNKNOWN_RESULT;
        }
        return GameValidity.VALID;
    }

    private TeamResult computeTeamResult(Collection<GamePlayerStats> members) {
        return new TeamResult(
                members.stream().collect(Collectors.toMap(GamePlayerStats::slotHolder, this::computeArmyResult)));
    }

    private TeamResult.ArmyResult computeArmyResult(GamePlayerStats member) {
        return computeArmyOutcome(reportedArmyResults.getOrDefault(member.armyIndex(), Map.of()).values());
    }

    static TeamResult.ArmyResult computeArmyOutcome(Collection<ResultDetails> resultDetails) {
        if (resultDetails.isEmpty()) {
            return UNKNOWN_OUTCOME;
        }

        int score = resultDetails.stream()
                                 .collect(Collectors.groupingBy(ResultDetails::score, Collectors.counting()))
                                 .entrySet()
                                 .stream()
                                 .max(Map.Entry.<Integer, Long>comparingByValue()
                                               .thenComparing(Map.Entry.comparingByKey()))
                                 .orElseThrow()
                                 .getKey();

        List<Map.Entry<ResultDetails.Outcome, Long>> outcomeVotes = resultDetails.stream()
                                                                                 .collect(Collectors.groupingBy(
                                                                                         ResultDetails::outcome,
                                                                                         Collectors.counting()))
                                                                                 .entrySet()
                                                                                 .stream()
                                                                                 .sorted(Map.Entry.<ResultDetails.Outcome, Long>comparingByValue()
                                                                                                  .reversed())
                                                                                 .toList();

        long topVotes = outcomeVotes.getFirst().getValue();
        long nextVotes = outcomeVotes.size() > 1 ? outcomeVotes.get(1).getValue() : 0;

        TeamResult.Outcome outcome = isDecisive(topVotes, nextVotes) ?
                                     convertToOutcomeResult(outcomeVotes.getFirst().getKey()) :
                                     TeamResult.Outcome.UNKNOWN;
        return new TeamResult.ArmyResult(outcome, score);
    }

    /// Whether the most voted outcome is accepted over the next most voted outcome. It is accepted when it is
    /// unopposed, when more than one vote backs it against a single opposing vote, or when it leads by at least 3
    /// votes. Tied outcomes are never decisive.
    private static boolean isDecisive(long topVotes, long nextVotes) {
        return nextVotes == 0 || (topVotes > 1 && nextVotes == 1) || topVotes >= nextVotes + 3;
    }

    static TeamResult.Outcome convertToOutcomeResult(ResultDetails.Outcome outcome) {
        return switch (outcome) {
            case ResultDetails.Outcome.Known.VICTORY -> TeamResult.Outcome.VICTORY;
            case ResultDetails.Outcome.Known.DEFEAT -> TeamResult.Outcome.DEFEAT;
            case ResultDetails.Outcome.Known.DRAW, ResultDetails.Outcome.Known.MUTUAL_DRAW -> TeamResult.Outcome.DRAW;
            case ResultDetails.Outcome.Unknown _ -> TeamResult.Outcome.UNKNOWN;
        };
    }

}
