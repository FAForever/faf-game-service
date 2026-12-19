package com.faforever.server.game.event;

import com.faforever.server.game.dto.GameSnapshot;

public record GameSnapshotEvent(
        GameSnapshot snapshot
) implements GameEvent {
    @Override
    public int gameId() {
        return snapshot().gameId();
    }
}
