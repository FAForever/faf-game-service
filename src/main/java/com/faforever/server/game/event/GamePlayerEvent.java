package com.faforever.server.game.event;

public sealed interface GamePlayerEvent extends GameEvent {

    int playerId();

    record Connected(
            int gameId,
            int playerId
    ) implements GamePlayerEvent {}

    record Left(
            int gameId,
            int playerId
    ) implements GamePlayerEvent {}

}
