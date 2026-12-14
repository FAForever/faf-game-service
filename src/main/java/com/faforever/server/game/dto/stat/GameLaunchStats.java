package com.faforever.server.game.dto.stat;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.game.dto.setting.FAFMap;

import java.util.Set;

public record GameLaunchStats(
        String title,
        FAFMap map,
        GameValidity validity,
        GameVictory victory,
        Set<GamePlayerStats> playerStats
) {
    public GameLaunchStats {
        playerStats = Set.copyOf(playerStats);
    }
}
