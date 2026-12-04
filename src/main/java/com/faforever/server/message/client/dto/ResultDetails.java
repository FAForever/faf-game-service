package com.faforever.server.message.client.dto;

import java.util.List;
import java.util.Locale;

public record ResultDetails(
        Outcome outcome,
        int score,
        List<String> metadata
) {
    public ResultDetails {
        metadata = List.copyOf(metadata);
    }

    public sealed interface Outcome {

        enum Known implements Outcome {
            VICTORY, DEFEAT, DRAW, MUTUAL_DRAW
        }

        record Unknown(String value) implements Outcome {}

        static Outcome of(String value) {
            try {
                return Known.valueOf(value.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException _) {
                return new Unknown(value);
            }
        }
    }
}
