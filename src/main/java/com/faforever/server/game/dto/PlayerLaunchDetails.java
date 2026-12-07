package com.faforever.server.game.dto;

import com.faforever.server.message.client.dto.Faction;
import org.jspecify.annotations.Nullable;

import java.util.Map;

public sealed interface PlayerLaunchDetails {

    long sessionId();

    GamePlayer player();

    Map<String, String> gameOptions();

    @Nullable Integer mapPosition();

    @Nullable Integer expectedPlayers();

    @Nullable Integer team();

    @Nullable Faction faction();

    record Manual(
            long sessionId,
            GamePlayer player
    ) implements PlayerLaunchDetails {

        @Override
        public Map<String, String> gameOptions() {
            return Map.of();
        }

        @Override
        public @Nullable Integer mapPosition() {
            return null;
        }

        @Override
        public @Nullable Integer expectedPlayers() {
            return null;
        }

        @Override
        public @Nullable Integer team() {
            return null;
        }

        @Override
        public @Nullable Faction faction() {
            return null;
        }
    }

    record Automatic(
            long sessionId,
            GamePlayer player,
            Map<String, String> gameOptions,
            Integer mapPosition,
            Integer expectedPlayers,
            Integer team,
            Faction faction
    ) implements PlayerLaunchDetails {}
}
