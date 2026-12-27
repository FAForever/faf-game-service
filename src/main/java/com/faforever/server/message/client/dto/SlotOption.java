package com.faforever.server.message.client.dto;

import com.faforever.server.jackson.KeyNames;
import com.faforever.server.jackson.KeyedOptionSerializer;
import com.faforever.server.jackson.SlotOptionDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonSerialize;

/// A slot's option from `PlayerOption` or `AIOption`, read and written as `[key, value]`. [SlotOptionDeserializer]
/// matches the key with the [KeyNames] case-insensitively, keeping every other key as [Other]. Older lobbies send
/// the color as `PlayerColor`.
@KeyNames(other = SlotOption.Other.class, value = {
        @KeyNames.Key(value = SlotOption.StartSpot.class, name = SlotOption.StartSpot.KEY),
        @KeyNames.Key(value = SlotOption.Team.class, name = SlotOption.Team.KEY),
        @KeyNames.Key(value = SlotOption.Color.class, names = {SlotOption.Color.KEY, "PlayerColor"}),
        @KeyNames.Key(value = SlotOption.Faction.class, name = SlotOption.Faction.KEY),
        @KeyNames.Key(value = SlotOption.Army.class, name = SlotOption.Army.KEY)
})
@JsonSerialize(using = KeyedOptionSerializer.class)
@JsonDeserialize(using = SlotOptionDeserializer.class)
public sealed interface SlotOption<T> extends KeyedOption<T> {

    sealed interface Indexed extends SlotOption<Integer> {}

    record StartSpot(Integer value) implements Indexed {
        public static final String KEY = "StartSpot";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Team(Integer value) implements Indexed {
        public static final String KEY = "Team";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Color(Integer value) implements Indexed {
        public static final String KEY = "Color";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Faction(Integer value) implements Indexed {
        public static final String KEY = "Faction";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Army(Integer value) implements Indexed {
        public static final String KEY = "Army";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Other(
            String key,
            OptionValue value
    ) implements SlotOption<OptionValue> {}
}
