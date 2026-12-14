package com.faforever.server.game.dto.setting;

import org.jspecify.annotations.Nullable;

public sealed interface FAFMap {

    @Nullable
    Integer id();

    boolean ranked();

    record Vault(
            Integer id,
            boolean ranked
    ) implements FAFMap {}

    final class Neroxis implements FAFMap {

        public static final Neroxis INSTANCE = new Neroxis();

        private Neroxis() {}

        @Override
        public @Nullable Integer id() {
            return null;
        }

        @Override
        public boolean ranked() {
            return true;
        }
    }

    final class Unknown implements FAFMap {

        public static final Unknown INSTANCE = new Unknown();

        private Unknown() {}

        @Override
        public @Nullable Integer id() {
            return null;
        }

        @Override
        public boolean ranked() {
            return false;
        }
    }

}
