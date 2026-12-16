package com.faforever.server.player;

import jakarta.enterprise.context.ApplicationScoped;

/// Lets the integration tests, outside this package, see sessions and run the scheduled game listing broadcast that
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

    public void sendDirtyGames() {
        playerRegistry.sendDirtyGames();
    }
}
