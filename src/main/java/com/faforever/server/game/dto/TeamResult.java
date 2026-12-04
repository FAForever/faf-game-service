package com.faforever.server.game.dto;

import java.util.Map;

public record TeamResult(
        Outcome outcome,
        Map<SlotHolder.Occupied, ArmyResult> teamMemberResults
) {
    public TeamResult {
        teamMemberResults = Map.copyOf(teamMemberResults);
    }

    public record ArmyResult(
            Outcome outcome,
            int score
    ) {}

    public enum Outcome {
        VICTORY, DEFEAT, DRAW, UNKNOWN
    }
}
