package com.faforever.server.micrometer;

import com.faforever.server.message.service.PlayerSessionState;
import io.micrometer.common.annotation.ValueResolver;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

@Singleton
public class PlayerSessionStateResolver implements ValueResolver {
    @Override
    public String resolve(@Nullable Object parameter) {
        if (!(parameter instanceof PlayerSessionState playerSessionState)) {
            return "";
        }


        return switch (playerSessionState.state()) {
            case PlayerSessionState.State.New _ -> "new";
            case PlayerSessionState.State.Existing _ -> "existing";
            case PlayerSessionState.State.Gone _ -> "gone";
        };
    }
}
