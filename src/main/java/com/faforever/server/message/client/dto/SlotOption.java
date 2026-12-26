package com.faforever.server.message.client.dto;

import java.util.Locale;

public sealed interface SlotOption<T> {

    String key();

    T value();

    record StartSpot(Integer value) implements SlotOption<Integer> {
        public static final String KEY = "startspot";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Team(Integer value) implements SlotOption<Integer> {
        public static final String KEY = "team";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Color(Integer value) implements SlotOption<Integer> {
        public static final String KEY = "color";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Faction(Integer value) implements SlotOption<Integer> {
        public static final String KEY = "faction";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Army(Integer value) implements SlotOption<Integer> {
        public static final String KEY = "army";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Other(
            String key,
            OptionValue value
    ) implements SlotOption<OptionValue> {}

    static SlotOption<?> of(String key, OptionValue value) {
        return switch (key.toLowerCase(Locale.ROOT)) {
            case Team.KEY -> new Team(value.intValue());
            case StartSpot.KEY -> new StartSpot(value.intValue());
            case Color.KEY, "playercolor" -> new Color(value.intValue());
            case Faction.KEY -> new Faction(value.intValue());
            case Army.KEY -> new Army(value.intValue());
            default -> new Other(key, value);
        };
    }
}
