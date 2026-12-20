package com.faforever.server.game.event;

public sealed interface GameEvent permits GameLifecycleEvent, GamePlayerEvent, GameSnapshotEvent, GameTeamkillEvent,
        GameUpdateEvent {

    int gameId();

}
