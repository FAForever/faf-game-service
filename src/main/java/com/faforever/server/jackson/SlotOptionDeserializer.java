package com.faforever.server.jackson;

import com.faforever.server.message.client.dto.SlotOption;

import java.util.Map;

import static java.util.Map.entry;

public class SlotOptionDeserializer extends KeyedOptionDeserializer<SlotOption<?>> {

    public SlotOptionDeserializer() {
        super(SlotOption.class, Map.ofEntries(
                entry(SlotOption.StartSpot.KEY, value -> new SlotOption.StartSpot(value.intValue())),
                entry(SlotOption.Team.KEY, value -> new SlotOption.Team(value.intValue())),
                entry(SlotOption.Color.KEY, value -> new SlotOption.Color(value.intValue())),
                entry(SlotOption.Color.ALIAS, value -> new SlotOption.Color(value.intValue())),
                entry(SlotOption.Faction.KEY, value -> new SlotOption.Faction(value.intValue())),
                entry(SlotOption.Army.KEY, value -> new SlotOption.Army(value.intValue()))
                                             ), SlotOption.Other::new);
    }
}
