package com.faforever.server.game.event;

/// A player of a live game killed a teammate, `gameTime` seconds into the game.
public record GameTeamkillEvent(
        int gameId,
        int teamkillerId,
        int victimId,
        int gameTime
) implements GameEvent {}
