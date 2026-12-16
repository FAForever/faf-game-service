package com.faforever.server.game.dto.stat;

import com.faforever.server.game.dto.setting.SlotHolder;

public record GamePlayerStats(
        SlotHolder.Occupied slotHolder,
        int factionIndex,
        int colorIndex,
        int teamIndex,
        int armyIndex,
        int slot
) {}
