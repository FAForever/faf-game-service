package com.faforever.server.game.instance;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.service.ServiceGameRequest;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GameHandlerFactoryTest {

    private static final int GAME_ID = 101;
    private static final String TITLE = "title";
    private static final String MAP_NAME = "scmp_007";
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final GameType.ServiceControlled MATCHMAKER = new GameType.ServiceControlled("matchmaker");
    private static final GameDetails DETAILS = new GameDetails(new Visibility.Public(Set.of()), null,
                                                               new Leaderboard(1, "global"), MATCHMAKER,
                                                               new FeaturedMod(1, "faf"), HOST,
                                                               new RatingRange(false, null, null));
    private static final int SLOTS = 4;

    @SuppressWarnings("unchecked")
    private final Instance<GameHandler> gameHandlerInstance = mock(Instance.class);
    private final GameHandler gameHandler = mock(GameHandler.class);
    private final List<GameSetup> gameSetups = new ArrayList<>();
    private final GameHandlerFactory gameHandlerFactory = new GameHandlerFactory(gameHandlerInstance);

    /// Records the [GameSetup] the handler would be injected with.
    @BeforeEach
    void setUp() {
        when(gameHandlerInstance.get()).thenAnswer(_ -> {
            gameSetups.add(GameHandlerFactory.gameSetup());
            return gameHandler;
        });
    }

    @Test
    void testCreateBindsGameSetup() {
        GameHandler created = gameHandlerFactory.create(GAME_ID, TITLE, MAP_NAME, DETAILS);

        assertSame(gameHandler, created);
        assertEquals(List.of(new GameSetup(GAME_ID, TITLE, MAP_NAME, DETAILS)), gameSetups);
    }

    @Test
    void testGameSetupOnlyAvailableWhileCreatingGame() {
        IllegalStateException exception = assertThrows(IllegalStateException.class, GameHandlerFactory::gameSetup);

        assertEquals("GameSetup can only be injected while a game is being created", exception.getMessage());
    }

    @Test
    void testCreateServiceGameInitializesSettingsFromRequest() {
        Map<String, String> gameOptions = Map.of("Share", "ShareUntilDeath");
        List<ServiceGameRequest.LaunchParameters> launchParameters = List.of(
                new ServiceGameRequest.LaunchParameters(10, HOST.id(), 1, 2, Faction.UEF));
        ServiceGameRequest request = new ServiceGameRequest("request", TITLE, MAP_NAME, MATCHMAKER, gameOptions, 1, 1,
                                                            HOST.id(), launchParameters);

        GameHandler created = gameHandlerFactory.createServiceGame(GAME_ID, request, DETAILS);

        assertSame(gameHandler, created);
        assertEquals(List.of(new GameSetup(GAME_ID, TITLE, MAP_NAME, DETAILS)), gameSetups);
        verify(gameHandler).initializeServiceRequestSettings(gameOptions, launchParameters);
    }

    @Test
    void testRestoreRestoresState() {
        GameSnapshot snapshot = new GameSnapshot(GAME_ID, GameHandlerState.LOBBY, null, null,
                                                 GameSnapshot.Details.of(DETAILS), List.of(),
                                                 new GameSnapshot.Settings(TITLE, MAP_NAME, SLOTS, List.of(), List.of(),
                                                                           List.of(), List.of()),
                                                 new GameSnapshot.Results(0, Set.of(), List.of(), List.of(),
                                                                          List.of(), false),
                                                 List.of());
        GameHandler restored = gameHandlerFactory.restore(snapshot);

        assertSame(gameHandler, restored);
        assertEquals(List.of(new GameSetup(GAME_ID, TITLE, MAP_NAME, DETAILS)), gameSetups);
        verify(gameHandler).restore(snapshot);
    }

    @Test
    void testDestroy() {
        gameHandlerFactory.destroy(gameHandler);

        verify(gameHandlerInstance).destroy(gameHandler);
    }
}
