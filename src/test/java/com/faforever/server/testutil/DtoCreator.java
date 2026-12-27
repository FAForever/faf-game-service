package com.faforever.server.testutil;

import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.message.client.dto.SlotOption;

public class DtoCreator {

    public static GameSnapshot.SlotOption slotOption(Object holder, SlotOption<?> option) {
        return new GameSnapshot.SlotOption(switch (holder) {
            case String aiName -> new GameSnapshot.Holder.AI(aiName);
            case Integer playerId -> new GameSnapshot.Holder.Player(playerId);
            default -> throw new UnsupportedOperationException("Only int or string supported as holder");
        }, option);
    }

}
