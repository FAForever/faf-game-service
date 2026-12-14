package com.faforever.server.game;

import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.mockito.Mockito.when;

/**
 * Produces mocked {@link GameHandler}s for component tests, recording which handlers were created and destroyed. Each
 * handler reports the game id and details of the {@link GameSetup} it was created with. Inject it into a test to make it a component.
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
    GameHandler gameHandler(GameSetup gameSetup) {
        GameHandler gameHandler = Mockito.mock(GameHandler.class);
        when(gameHandler.getGameId()).thenReturn(gameSetup.gameId());
        when(gameHandler.getDetails()).thenReturn(gameSetup.details());
        created.add(gameHandler);
        return gameHandler;
    }

    void dispose(@Disposes GameHandler gameHandler) {
        destroyed.add(gameHandler);
    }
}
