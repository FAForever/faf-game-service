package com.faforever.server.jackson;

import com.faforever.server.message.client.GameOption;

public class GameOptionDeserializer extends KeyedOptionDeserializer<GameOption<?>> {

    public GameOptionDeserializer() {
        super(GameOption.class);
    }
}
