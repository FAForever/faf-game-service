package com.faforever.server.jackson;

import com.faforever.server.message.client.dto.SlotOption;

public class SlotOptionDeserializer extends KeyedOptionDeserializer<SlotOption<?>> {

    public SlotOptionDeserializer() {
        super(SlotOption.class);
    }
}
