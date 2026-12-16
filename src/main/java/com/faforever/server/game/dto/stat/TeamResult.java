package com.faforever.server.game.dto.stat;

import com.faforever.server.game.dto.setting.SlotHolder;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public record TeamResult(
        Map<SlotHolder.Occupied, ArmyResult> armyResultsMap
) {
    public TeamResult {
        armyResultsMap = Map.copyOf(armyResultsMap);
    }

    public Outcome outcome() {
        if (armyResultsMap.isEmpty()) {
            return TeamResult.Outcome.UNKNOWN;
        }

        Set<Outcome> armyOutcomes = armyResultsMap.values()
                                                  .stream()
                                                  .map(TeamResult.ArmyResult::outcome)
                                                  .collect(Collectors.toSet());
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

    public record ArmyResult(
            Outcome outcome,
            int score
    ) {}

    public enum Outcome {
        VICTORY, DEFEAT, DRAW, UNKNOWN
    }
}
