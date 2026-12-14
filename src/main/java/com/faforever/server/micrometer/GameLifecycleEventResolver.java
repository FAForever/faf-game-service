package com.faforever.server.micrometer;

import com.faforever.server.game.event.GameLifecycleEvent;
import io.micrometer.common.annotation.ValueResolver;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

@Singleton
public class GameLifecycleEventResolver implements ValueResolver {
    @Override
    public String resolve(@Nullable Object parameter) {
        if (!(parameter instanceof GameLifecycleEvent gameLifecycleEvent)) {
            return "";
        }


        return switch (gameLifecycleEvent) {
            case GameLifecycleEvent.Cancelled _ -> "cancelled";
            case GameLifecycleEvent.Finished _ -> "finished";
            case GameLifecycleEvent.Launched _ -> "launched";
        };
    }
}
