package com.faforever.server.player;

import com.faforever.server.player.dto.LeaderboardRating;
import jakarta.enterprise.context.ApplicationScoped;
import org.jspecify.annotations.Nullable;

/// Lets the integration tests, outside this package, see sessions and ratings and run the scheduled game listing broadcast that
/// the `%test` profile disables.
@ApplicationScoped
public class PlayerRegistryTestAccess {

    private final PlayerRegistry playerRegistry;

    PlayerRegistryTestAccess(PlayerRegistry playerRegistry) {
        this.playerRegistry = playerRegistry;
    }

    public boolean hasSession(long sessionId) {
        return playerRegistry.getSessionMap().containsKey(sessionId);
    }

    public @Nullable LeaderboardRating rating(int playerId, int leaderboardId) {
        Player player = playerRegistry.getPlayerIdMap().get(playerId);
        return player == null ? null : player.getLeaderboardRatings().get(leaderboardId);
    }

    public void sendDirtyGames() {
        playerRegistry.sendDirtyGames();
    }
}
