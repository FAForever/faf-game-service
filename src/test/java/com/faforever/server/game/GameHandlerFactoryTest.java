package com.faforever.server.game;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.game.instance.GameSetup;
import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.message.client.GameOption;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.OptionValue;
import com.faforever.server.message.service.ServiceGameRequest;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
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

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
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

    @Inject
    GameHandlerFactory gameHandlerFactory;
    @Inject
    GameHandlerProducer gameHandlerProducer;

    private GameHandler gameHandler;
    private List<GameSetup> gameSetups;

    @BeforeEach
    void setUp() {
        gameHandler = gameHandlerProducer.gameHandler;
        gameSetups = gameHandlerProducer.gameSetups;
    }

    @Test
    void testCreateBindsGameSetup() {
        GameHandler created = gameHandlerFactory.create(GAME_ID, TITLE, MAP_NAME, DETAILS);

        assertSame(gameHandler, created);
        assertEquals(
                List.of(new GameSetup(GAME_ID, TITLE, MAP_NAME, DETAILS, GameSetup.AdditionalDetails.None.INSTANCE)),
                gameSetups);
    }

    @Test
    void testGameSetupOnlyAvailableWhileCreatingGame() {
        IllegalStateException exception = assertThrows(IllegalStateException.class, GameHandlerFactory::gameSetup);

        assertEquals("GameSetup can only be injected while a game is being created", exception.getMessage());
    }

    private static final GameOption<?> DEFAULT_VICTORY = new GameOption.Victory(
            GameOption.Victory.Known.DEMORALIZATION);

    private static ServiceGameRequest.LaunchParameters launchParameters(int playerId, int mapPosition) {
        return new ServiceGameRequest.LaunchParameters(10L + playerId, playerId, mapPosition, 2, Faction.UEF);
    }

    private static ServiceGameRequest serviceGameRequest(Map<String, String> gameOptions) {
        return new ServiceGameRequest("request", TITLE, MAP_NAME, MATCHMAKER, gameOptions, 1, 1, HOST.id(),
                                      List.of(launchParameters(HOST.id(), 1)));
    }

    /// The game options the only created game was set up with.
    private List<GameOption<?>> createdGameOptions() {
        assertEquals(1, gameSetups.size());
        GameSetup.AdditionalDetails additionalDetails = gameSetups.getFirst().additionalDetails();
        if (!(additionalDetails instanceof GameSetup.AdditionalDetails.GameOptions(List<GameOption<?>> options))) {
            throw new AssertionError("Game was not set up with game options: " + additionalDetails);
        }
        return options;
    }

    /// The slots come first, as a lowered slot count clears the start spots above it, followed by the default
    /// victory condition and then the request's options.
    @Test
    void testCreateServiceGameInitializesSettingsFromRequest() {
        GameHandler created = gameHandlerFactory.createServiceGame(
                GAME_ID, serviceGameRequest(Map.of("Share", "ShareUntilDeath")), DETAILS);

        assertSame(gameHandler, created);
        assertEquals(List.of(new GameSetup(GAME_ID, TITLE, MAP_NAME, DETAILS,
                                           new GameSetup.AdditionalDetails.GameOptions(
                                                   List.of(new GameOption.Slots(1), DEFAULT_VICTORY,
                                                           new GameOption.Share(
                                                                   GameOption.Share.Known.SHARE_UNTIL_DEATH))))),
                     gameSetups);
    }

    @Test
    void testCreateServiceGameSlotsAreHighestMapPosition() {
        ServiceGameRequest request = new ServiceGameRequest("request", TITLE, MAP_NAME, MATCHMAKER, Map.of(), 1, 1,
                                                            HOST.id(),
                                                            List.of(launchParameters(HOST.id(), 3),
                                                                    launchParameters(2, 1)));

        gameHandlerFactory.createServiceGame(GAME_ID, request, DETAILS);

        assertEquals(List.of(new GameOption.Slots(3), DEFAULT_VICTORY), createdGameOptions());
    }

    /// The options are read like the game's own GameOption messages, so keys and known values match
    /// case-insensitively. A victory condition in the request replaces the default one, as it is applied after it.
    @Test
    void testCreateServiceGameParsesKnownGameOptions() {
        gameHandlerFactory.createServiceGame(GAME_ID, serviceGameRequest(Map.of("victory", "SANDBOX")), DETAILS);

        assertEquals(List.of(new GameOption.Slots(1), DEFAULT_VICTORY,
                             new GameOption.Victory(GameOption.Victory.Known.SANDBOX)), createdGameOptions());
    }

    @Test
    void testCreateServiceGameKeepsUnknownGameOptions() {
        gameHandlerFactory.createServiceGame(GAME_ID, serviceGameRequest(Map.of("Timeouts", "3")), DETAILS);

        assertEquals(List.of(new GameOption.Slots(1), DEFAULT_VICTORY,
                             new GameOption.Other("Timeouts", new OptionValue.Str("3"))), createdGameOptions());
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
        assertEquals(List.of(new GameSetup(GAME_ID, TITLE, MAP_NAME, DETAILS,
                                           new GameSetup.AdditionalDetails.Snapshot(snapshot))), gameSetups);
    }

    @Test
    void testDestroy() {
        GameHandler created = gameHandlerFactory.create(GAME_ID, TITLE, MAP_NAME, DETAILS);

        gameHandlerFactory.destroy(created);

        assertEquals(List.of(gameHandler), gameHandlerProducer.destroyed);
    }

    /// Stands in for the real [GameHandler], recording the [GameSetup] each handler is created with and the handlers
    /// destroyed.
    @Singleton
    static class GameHandlerProducer {
        final GameHandler gameHandler = mock(GameHandler.class);
        final List<GameSetup> gameSetups = new ArrayList<>();
        final List<GameHandler> destroyed = new ArrayList<>();

        @Produces
        @Dependent
        GameHandler gameHandler(GameSetup gameSetup) {
            gameSetups.add(gameSetup);
            return gameHandler;
        }

        void destroy(@Disposes GameHandler gameHandler) {
            destroyed.add(gameHandler);
        }
    }
}
