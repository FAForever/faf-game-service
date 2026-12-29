package com.faforever.server.game.instance;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.message.client.GameOption;

import java.util.List;

public record GameSetup(
        int gameId,
        String title,
        String mapName,
        GameDetails details,
        AdditionalDetails additionalDetails
) {

    public sealed interface AdditionalDetails {

        record Snapshot(GameSnapshot snapshot) implements AdditionalDetails {}

        record GameOptions(List<GameOption<?>> options) implements AdditionalDetails {
            public GameOptions {
                options = List.copyOf(options);
            }
        }

        final class None implements AdditionalDetails {

            public static final None INSTANCE = new None();

            private None() {}
        }
    }

}
