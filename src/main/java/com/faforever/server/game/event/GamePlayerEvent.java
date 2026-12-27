package com.faforever.server.game.event;

public sealed interface GamePlayerEvent extends GameEvent {

    int playerId();

    record Left(
            int gameId,
            int playerId
    ) implements GamePlayerEvent {}

}
