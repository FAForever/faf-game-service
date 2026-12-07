package com.faforever.server.message.client.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

public sealed interface GameType {

    String type();

    enum PlayerControlled implements GameType {
        @JsonProperty("custom") CUSTOM,
        @JsonProperty("coop") COOP;

        @Override
        public String type() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    record ServiceControlled(
            @JsonValue String type
    ) implements GameType {}

    @JsonCreator
    static GameType of(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "custom" -> PlayerControlled.CUSTOM;
            case "coop" -> PlayerControlled.COOP;
            case String type -> new ServiceControlled(type);
        };
    }
}
