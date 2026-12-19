package com.faforever.server.game.event;

public sealed interface GameEvent permits GameLifecycleEvent, GamePlayerEvent, GameSnapshotEvent, GameUpdateEvent {

    int gameId();

}
