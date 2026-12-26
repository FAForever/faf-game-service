package com.faforever.server.testutil;

import com.faforever.server.game.dto.GameSnapshot;

import java.util.Locale;

public class DtoCreator {

    public static GameSnapshot.Option option(String key, String value) {
        return new GameSnapshot.Option(key.toLowerCase(Locale.ROOT), value);
    }

    public static GameSnapshot.SlotOption slotOption(Object holder, String key, String value) {
        return new GameSnapshot.SlotOption(switch (holder) {
            case String aiName -> new GameSnapshot.Holder.AI(aiName);
            case Integer playerId -> new GameSnapshot.Holder.Player(playerId);
            default -> throw new UnsupportedOperationException("Only int or string supported as holder");
        }, option(key, value));
    }

}
