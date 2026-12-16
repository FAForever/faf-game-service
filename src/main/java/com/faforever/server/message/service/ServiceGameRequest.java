package com.faforever.server.message.service;

import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameType;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public record ServiceGameRequest(
        String requestId,
        String gameTitle,
        String mapName,
        GameType.ServiceControlled gameType,
        Map<String, String> gameOptions,
        int leaderboardId,
        int featuredModId,
        int hostId,
        Collection<LaunchParameters> playerLaunchParameters
) {

    public ServiceGameRequest {
        playerLaunchParameters = List.copyOf(playerLaunchParameters);
    }

    public record LaunchParameters(
            long sessionId,
            int playerId,
            int mapPosition,
            int team,
            @JsonFormat(shape = JsonFormat.Shape.STRING)
            Faction faction
    ) {}

}
