package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameOperationResult;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.ResultDetails;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Gatherer;
import java.util.stream.Stream;

@Slf4j
@RequiredArgsConstructor
class GameResults {

    private static final Comparator<JsonStatsPayload.ArmyStats> STATS_COMPARATOR = Comparator.comparing(
            JsonStatsPayload.ArmyStats::general, Comparator.comparing(JsonStatsPayload.General::lastUpdateTick,
                                                                      Comparator.nullsFirst(
                                                                              Comparator.naturalOrder())));
    static final int MAX_DESYNCS = 20;
    static final Duration MIN_DURATION_PER_PLAYER = Duration.ofMinutes(1);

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
    private final Map<String, Map<Integer, JsonStatsPayload.ArmyStats>> reportedArmyStats = new ConcurrentHashMap<>();
    private final Map<Integer, GameOperationResult> reportedOperationResults = new ConcurrentHashMap<>();
    private final Set<Integer> desyncReporters = ConcurrentHashMap.newKeySet();
    private long desyncs;
    private boolean ratingEnforced;

    void recordDesync() {
        desyncs++;
    }

    /// The game keeps reporting a desync for as long as it stays desynced, so only a player's first report counts.
    ///
    /// @return whether this is the player's first desync report
    boolean recordDesyncReporter(int playerId) {
        return desyncReporters.add(playerId);
    }

    void enforceRating() {
        ratingEnforced = true;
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

    void handleJsonStats(int playerId, List<JsonStatsPayload.@Nullable ArmyStats> allArmyStats) {
        Map<String, JsonStatsPayload.ArmyStats> armyStatsByName = allArmyStats.stream()
                                                                              .filter(Objects::nonNull)
                                                                              .collect(Collectors.toMap(
                                                                                      JsonStatsPayload.ArmyStats::name,
                                                                                      Function.identity(),
                                                                                      (armyStats1, armyStats2) -> Collections.max(
                                                                                              List.of(armyStats1,
                                                                                                      armyStats2),
                                                                                              STATS_COMPARATOR)));
        LOG.info("Player {} reported json stats for armies {}", playerId, reportedArmyStats.keySet());

        armyStatsByName.forEach((armyName, armyStats) -> {
            JsonStatsPayload.ArmyStats previousArmyStats = reportedArmyStats.computeIfAbsent(armyName,
                                                                                             _ -> new ConcurrentHashMap<>())
                                                                            .put(playerId, armyStats);
            if (previousArmyStats != null) {
                LOG.warn("Player {} reported duplicate stats given for army {}", playerId, armyName);
            }
        });
    }

    void handleOperationComplete(int playerId, GPGMessage.OperationComplete operationComplete) {
        GameOperationResult operationResult = new GameOperationResult(operationComplete.primary(),
                                                                      operationComplete.secondary(),
                                                                      operationComplete.time());
        if (reportedOperationResults.put(playerId, operationResult) != null) {
            LOG.warn("Player {} reported duplicate operation complete", playerId);
        }
    }

    GameSnapshot.Results snapshot() {
        List<GameSnapshot.ReportedResult> reportedResults = reportedArmyResults.entrySet()
                                                                               .stream()
                                                                               .flatMap(army -> army.getValue()
                                                                                                    .entrySet()
                                                                                                    .stream()
                                                                                                    .map(report -> {
                                                                                                        ResultDetails result = report.getValue();
                                                                                                        return new GameSnapshot.ReportedResult(
                                                                                                                army.getKey(),
                                                                                                                report.getKey(),
                                                                                                                outcomeName(
                                                                                                                        result.outcome()),
                                                                                                                result.score(),
                                                                                                                result.metadata());
                                                                                                    }))
                                                                               .toList();
        List<GameSnapshot.ReportedStats> reportedStats = reportedArmyStats.entrySet()
                                                                          .stream()
                                                                          .flatMap(army -> army.getValue()
                                                                                               .entrySet()
                                                                                               .stream()
                                                                                               .map(report -> new GameSnapshot.ReportedStats(
                                                                                                       army.getKey(),
                                                                                                       report.getKey(),
                                                                                                       report.getValue())))
                                                                          .toList();
        List<GameSnapshot.ReportedOperation> reportedOperations = reportedOperationResults.entrySet()
                                                                                          .stream()
                                                                                          .map(entry -> new GameSnapshot.ReportedOperation(
                                                                                                  entry.getKey(),
                                                                                                  entry.getValue()))
                                                                                          .toList();
        return new GameSnapshot.Results(desyncs, Set.copyOf(desyncReporters), reportedOperations, reportedResults,
                                        reportedStats, ratingEnforced);
    }

    void restore(GameSnapshot.Results results) {
        desyncs = results.desyncs();
        desyncReporters.clear();
        desyncReporters.addAll(results.desyncReporters());
        ratingEnforced = results.ratingEnforced();
        reportedOperationResults.clear();
        results.reportedOperations()
               .forEach(report -> reportedOperationResults.put(report.playerId(), report.operationResult()));

        reportedArmyResults.clear();
        results.reportedResults()
               .forEach(report -> reportedArmyResults.computeIfAbsent(report.army(), _ -> new ConcurrentHashMap<>())
                                                     .put(report.playerId(),
                                                          new ResultDetails(ResultDetails.Outcome.of(report.outcome()),
                                                                            report.score(), report.metadata())));
        reportedArmyStats.clear();
        results.reportedStats()
               .forEach(report -> reportedArmyStats.computeIfAbsent(report.armyName(), _ -> new ConcurrentHashMap<>())
                                                   .put(report.playerId(), report.armyStats()));
    }

    private static String outcomeName(ResultDetails.Outcome outcome) {
        return switch (outcome) {
            case ResultDetails.Outcome.Known known -> known.name();
            case ResultDetails.Outcome.Unknown(String value) -> value;
        };
    }

    GameOutcomeStats.NonCoop computeOutcomeStatsNonCoop(GameValidity launchValidity,
                                                        Collection<GamePlayerStats> gamePlayerStats,
                                                        @Nullable Duration duration) {
        Set<TeamResult> teamResults = gamePlayerStats.stream()
                                                     .gather(BY_TEAM)
                                                     .map(this::computeTeamResult)
                                                     .collect(Collectors.toSet());
        boolean tooShort = duration != null && isTooShort(duration, gamePlayerStats);
        return new GameOutcomeStats.NonCoop(computeOutcomeValidity(launchValidity, tooShort, teamResults),
                                            teamResults);
    }

    private boolean isTooShort(Duration duration, Collection<GamePlayerStats> gamePlayerStats) {
        if (ratingEnforced) {
            return false;
        }

        long numPlayers = gamePlayerStats.stream().filter(stats -> stats.slotHolder() instanceof SlotHolder.Player)
                                         .count();
        return duration.compareTo(MIN_DURATION_PER_PLAYER.multipliedBy(numPlayers)) < 0;
    }

    GameOutcomeStats.Coop computeOutcomeStatsCoop(GameValidity launchValidity, String mapName, int numPlayers) {
        GameOperationResult operationResult = reportedOperationResults.values().stream().findFirst().orElse(null);
        return new GameOutcomeStats.Coop(computeOperationValidity(launchValidity), mapName, numPlayers,
                                         operationResult);
    }

    Map<GamePlayerStats, JsonStatsPayload.ArmyStats> computeArmyStats(
            Map<GamePlayerStats, String> gamePlayerStatsNameMap) {
        return gamePlayerStatsNameMap.entrySet().stream().flatMap(entry -> {
            Map<Integer, JsonStatsPayload.ArmyStats> armyStatsMap = reportedArmyStats.get(entry.getValue());
            if (armyStatsMap == null) {
                return Stream.of();
            }

            return armyStatsMap.values()
                               .stream()
                               .max(STATS_COMPARATOR)
                               .map(armyStats -> Map.entry(entry.getKey(), armyStats))
                               .stream();
        }).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private GameValidity computeOutcomeValidity(GameValidity launchValidity, boolean tooShort,
                                                Set<TeamResult> teamResults) {
        if (launchValidity != GameValidity.VALID) {
            return launchValidity;
        }

        Map<TeamResult.Outcome, Set<TeamResult>> teamsByOutcome = teamResults.stream()
                                                                             .collect(Collectors.groupingBy(
                                                                                     TeamResult::outcome,
                                                                                     Collectors.toSet()));

        if (desyncs > MAX_DESYNCS) {
            LOG.warn("Too many desyncs: {}", desyncs);
            return GameValidity.TOO_MANY_DESYNCS;
        } else if (tooShort) {
            LOG.info("Game too short");
            return GameValidity.TOO_SHORT;
        } else if (teamsByOutcome.containsKey(TeamResult.Outcome.UNKNOWN) &&
                   teamsByOutcome.getOrDefault(TeamResult.Outcome.VICTORY, Set.of()).size() != 1) {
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

    private GameValidity computeOperationValidity(GameValidity launchValidity) {
        if (launchValidity != GameValidity.COOP_NOT_RANKED) {
            return launchValidity;
        }

        if (desyncs > MAX_DESYNCS) {
            return GameValidity.TOO_MANY_DESYNCS;
        }

        if (reportedOperationResults.isEmpty()) {
            return GameValidity.UNKNOWN_RESULT;
        }

        return GameValidity.COOP_NOT_RANKED;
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
