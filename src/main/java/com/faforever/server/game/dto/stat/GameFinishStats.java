package com.faforever.server.game.dto.stat;

import com.faforever.server.domain.GameValidity;

import java.util.Set;

public record GameFinishStats(
        GameValidity validity,
        Set<TeamResult> teamResults
) {
    public GameFinishStats {
        teamResults = Set.copyOf(teamResults);
    }
}
