package com.faforever.server.player.event;

public sealed interface PlayerEvent permits PlayerSessionLifecycleEvent {
    int playerId();
}
