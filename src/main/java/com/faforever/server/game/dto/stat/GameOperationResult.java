package com.faforever.server.game.dto.stat;

import java.time.LocalTime;

public record GameOperationResult(
        boolean primary,
        boolean secondary,
        LocalTime time
) {
}
