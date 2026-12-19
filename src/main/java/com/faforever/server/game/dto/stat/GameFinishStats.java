package com.faforever.server.game.dto.stat;

import com.faforever.server.message.client.dto.JsonStatsPayload;

import java.util.Map;

public record GameFinishStats(
        GameOutcomeStats outcomeStats,
        Map<GamePlayerStats, JsonStatsPayload.ArmyStats> armyStats
) {
    public GameFinishStats {
        armyStats = Map.copyOf(armyStats);
    }
}
