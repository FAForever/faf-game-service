package com.faforever.server.game.event;

public sealed interface GameEvent permits GameDesyncEvent, GameLifecycleEvent, GamePlayerEvent, GameSnapshotEvent,
        GameTeamkillEvent, GameUpdateEvent {

    int gameId();

}
