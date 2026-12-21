package com.faforever.server.game.event;

import java.time.Instant;

public record GameDesyncEvent(
        int gameId,
        int playerId,
        Instant reportedAt,
        int gameTime
) implements GameEvent {}
