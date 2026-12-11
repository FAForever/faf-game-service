package com.faforever.server.game;

import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Produces mocked {@link GameHandler}s for component tests, recording which handlers were created and destroyed. Each
 * handler reports the game id it was initialized with. Inject it into a test to make it a component.
 */
@Singleton
class MockGameHandlers {

    private final List<GameHandler> created = Collections.synchronizedList(new ArrayList<>());
    private final List<GameHandler> destroyed = Collections.synchronizedList(new ArrayList<>());

    GameHandler getLastCreated() {
        return created.getLast();
    }

    boolean wasDestroyed(GameHandler gameHandler) {
        return destroyed.contains(gameHandler);
    }

    int getDestroyedCount(GameHandler gameHandler) {
        return Collections.frequency(destroyed, gameHandler);
    }

    @Produces
    @Dependent
    GameHandler gameHandler() {
        GameHandler gameHandler = Mockito.mock(GameHandler.class);
        AtomicReference<@Nullable Integer> gameId = new AtomicReference<>();
        doAnswer(invocation -> {
            gameId.set(invocation.getArgument(0));
            return null;
        }).when(gameHandler).initializeDetails(anyInt(), any(), any(), any());
        when(gameHandler.getGameId()).thenAnswer(_ -> gameId.get());
        created.add(gameHandler);
        return gameHandler;
    }

    void dispose(@Disposes GameHandler gameHandler) {
        destroyed.add(gameHandler);
    }
}
