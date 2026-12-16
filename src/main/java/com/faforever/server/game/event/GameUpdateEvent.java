package com.faforever.server.game.event;

import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.player.PlayerGameFilter;

public record GameUpdateEvent(
        GameInfo gameInfo,
        PlayerGameFilter playerGameFilter
) implements GameEvent {
    @Override
    public int gameId() {
        return gameInfo.uid();
    }
}
