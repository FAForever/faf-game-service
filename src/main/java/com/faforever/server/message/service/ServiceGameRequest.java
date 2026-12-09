package com.faforever.server.message.service;

import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameType;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Request from a service (e.g. the matchmaker) to launch a game for a set of players.
 *
 * <p>Every player must either have no game state or hold a {@link PlayerLockRequest player lock} for
 * {@link #gameType()}. A launch request consumes the locks of the players it covers, whatever the outcome:
 * <ul>
 *     <li><b>Accepted:</b> each lock is replaced by the player's launching state and then by their in-game state.</li>
 *     <li><b>Rejected</b> (a player is unavailable, or the leaderboard, featured mod, players or host cannot be
 *     resolved), <b>response not delivered</b>, or <b>a player fails to launch after acceptance</b>: the locks are
 *     <em>not</em> restored. The service learns of a failure after acceptance through a game launch failure for the
 *     returned game id.</li>
 * </ul>
 * Every player is checked before a rejection, so a rejected request releases the locks of all its players that
 * held one for {@link #gameType()}. Acquire the locks again before retrying the launch.
 */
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
