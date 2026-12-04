package com.faforever.server.game.dto;

public record GamePlayerStats(
        SlotHolder.Occupied slotHolder,
        int factionIndex,
        int colorIndex,
        int teamIndex,
        int armyIndex,
        int slot
) {}
