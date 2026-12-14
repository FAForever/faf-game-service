package com.faforever.server.game.event;

public sealed interface GameEvent permits GameLifecycleEvent, GamePlayerEvent, GameUpdateEvent {

    int gameId();

}
