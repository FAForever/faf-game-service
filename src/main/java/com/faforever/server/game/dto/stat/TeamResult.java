package com.faforever.server.game.dto.stat;

import com.faforever.server.game.dto.setting.SlotHolder;

import java.util.Map;

public record TeamResult(
        Map<SlotHolder.Occupied, ArmyResult> armyResultsMap
) {
    public TeamResult {
        armyResultsMap = Map.copyOf(armyResultsMap);
    }

    public record ArmyResult(
            Outcome outcome,
            int score
    ) {}

    public enum Outcome {
        VICTORY, DEFEAT, DRAW, UNKNOWN
    }
}
