package com.faforever.server.game;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.RatingRange;
import com.faforever.server.game.dto.Visibility;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.player.GameInfoWithFilter;
import com.faforever.server.player.PlayerGameFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
class GameRegistryTest {

    private static final int MAX_GAME_ID = 100;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final String TITLE = "title";
    private static final String MAP_NAME = "scmp_007";
    private static final Leaderboard GLOBAL = new Leaderboard(1, "global");
    private static final Leaderboard LADDER = new Leaderboard(2, "ladder_1v1");
    private static final FeaturedMod FAF_MOD = new FeaturedMod(1, "faf");

    @Inject
    GameRegistry gameRegistry;
    @Inject
    MockGameHandlers gameHandlers;
    @Inject
    TestMeterRegistry meterRegistry;

    @InjectMock
    GameRegistryRepository gameRegistryRepository;

    @BeforeEach
    void setUp() {
        when(gameRegistryRepository.findMaxGameId()).thenReturn(Optional.of(MAX_GAME_ID));
    }

    private static GameDetails gameDetails(Leaderboard leaderboard) {
        return new GameDetails(new Visibility.Public(Set.of()), null, leaderboard, GameType.PlayerControlled.CUSTOM,
                               FAF_MOD, HOST, new RatingRange(false, null, null));
    }

    private static GameInfoWithFilter gameInfo(int gameId) {
        return new GameInfoWithFilter(new GameInfo(gameId, "Game " + gameId, HOST.name(),
                                                   GameType.PlayerControlled.CUSTOM, 8, 1, GameVisibility.PUBLIC,
                                                   false, GameStatus.OPEN, "faf", "global", Map.of(), MAP_NAME,
                                                   Instant.EPOCH, null, null, null, false, Map.of(), Set.of()),
                                      PlayerGameFilter.VISIBLE_TO_ALL);
    }

    private GameHandler create() {
        return gameRegistry.create(TITLE, MAP_NAME, gameDetails(GLOBAL));
    }

    /**
     * Creates a game whose handler reports {@code state} and {@code leaderboard} to the gauge.
     */
    private void createForGauge(GameHandler.State state, Leaderboard leaderboard) {
        GameHandler gameHandler = create();
        when(gameHandler.getState()).thenReturn(state);
        when(gameHandler.getDetails()).thenReturn(gameDetails(leaderboard));
    }

    private double activeGames(GameHandler.State state, Leaderboard leaderboard) {
        return meterRegistry.get("faf.games.active")
                            .tags("featuredMod", FAF_MOD.technicalName(), "state", state.name(), "leaderboard",
                                  leaderboard.technicalName())
                            .gauge()
                            .value();
    }

    @Test
    void testCreate() {
        GameHandler gameHandler = create();

        assertSame(gameHandlers.getLastCreated(), gameHandler);
        verify(gameHandler).initializeDetails(MAX_GAME_ID + 1, TITLE, MAP_NAME, gameDetails(GLOBAL));
        assertSame(gameHandler, gameRegistry.get(MAX_GAME_ID + 1));
        assertTrue(gameRegistry.contains(MAX_GAME_ID + 1));
    }

    @Test
    void testCreateAssignsIncreasingGameIds() {
        GameHandler first = create();
        GameHandler second = create();

        verify(first).initializeDetails(MAX_GAME_ID + 1, TITLE, MAP_NAME, gameDetails(GLOBAL));
        verify(second).initializeDetails(MAX_GAME_ID + 2, TITLE, MAP_NAME, gameDetails(GLOBAL));
        assertSame(first, gameRegistry.get(MAX_GAME_ID + 1));
        assertSame(second, gameRegistry.get(MAX_GAME_ID + 2));
    }

    @Test
    void testGameIdsStartAfterOneWithoutExistingGames() {
        when(gameRegistryRepository.findMaxGameId()).thenReturn(Optional.empty());

        GameHandler gameHandler = create();

        verify(gameHandler).initializeDetails(2, TITLE, MAP_NAME, gameDetails(GLOBAL));
    }

    @Test
    void testGetUnknownGame() {
        assertNull(gameRegistry.get(MAX_GAME_ID + 1));
        assertFalse(gameRegistry.contains(MAX_GAME_ID + 1));
    }

    @Test
    void testRemove() {
        GameHandler gameHandler = create();

        gameRegistry.remove(gameHandler);

        assertTrue(gameHandlers.wasDestroyed(gameHandler));
        assertNull(gameRegistry.get(MAX_GAME_ID + 1));
        assertFalse(gameRegistry.contains(MAX_GAME_ID + 1));
    }

    @Test
    void testRemoveTwiceDestroysOnce() {
        GameHandler gameHandler = create();

        gameRegistry.remove(gameHandler);
        gameRegistry.remove(gameHandler);

        assertEquals(1, gameHandlers.getDestroyedCount(gameHandler));
    }

    @Test
    void testRemoveHandlerNotRegistered() {
        GameHandler gameHandler = create();
        GameHandler otherHandler = mock();
        when(otherHandler.getGameId()).thenReturn(MAX_GAME_ID + 1);

        gameRegistry.remove(otherHandler);

        assertFalse(gameHandlers.wasDestroyed(otherHandler));
        assertFalse(gameHandlers.wasDestroyed(gameHandler));
        assertSame(gameHandler, gameRegistry.get(MAX_GAME_ID + 1));
    }

    @Test
    void testGetActiveGamesNoGames() {
        assertThat(gameRegistry.getActiveGames(), empty());
    }

    @Test
    void testGetActiveGames() {
        GameHandler gameHandler = create();
        when(gameHandler.createGameInfo()).thenReturn(gameInfo(MAX_GAME_ID + 1));

        assertThat(gameRegistry.getActiveGames(), contains(gameInfo(MAX_GAME_ID + 1)));
    }

    @Test
    void testGetActiveGamesFiltersNullGameInfo() {
        create();

        assertThat(gameRegistry.getActiveGames(), empty());
    }

    @Test
    void testGetActiveGamesMultipleGames() {
        GameHandler first = create();
        GameHandler second = create();
        when(first.createGameInfo()).thenReturn(gameInfo(MAX_GAME_ID + 1));
        when(second.createGameInfo()).thenReturn(gameInfo(MAX_GAME_ID + 2));

        assertThat(gameRegistry.getActiveGames(),
                   containsInAnyOrder(gameInfo(MAX_GAME_ID + 1), gameInfo(MAX_GAME_ID + 2)));
    }

    @Test
    void testGetActiveGamesExcludesRemovedGames() {
        GameHandler gameHandler = create();
        when(gameHandler.createGameInfo()).thenReturn(gameInfo(MAX_GAME_ID + 1));

        gameRegistry.remove(gameHandler);

        assertThat(gameRegistry.getActiveGames(), empty());
    }

    @Test
    void testUpdateGameMultiGaugeGroupsGames() {
        createForGauge(GameHandler.State.LOBBY, GLOBAL);
        createForGauge(GameHandler.State.LOBBY, GLOBAL);
        createForGauge(GameHandler.State.LIVE, GLOBAL);
        createForGauge(GameHandler.State.LIVE, LADDER);

        gameRegistry.updateGameMultiGauge();

        assertEquals(2, activeGames(GameHandler.State.LOBBY, GLOBAL));
        assertEquals(1, activeGames(GameHandler.State.LIVE, GLOBAL));
        assertEquals(1, activeGames(GameHandler.State.LIVE, LADDER));
    }

    @Test
    void testUpdateGameMultiGaugeDropsRowsWithoutGames() {
        createForGauge(GameHandler.State.LOBBY, GLOBAL);
        gameRegistry.updateGameMultiGauge();

        gameRegistry.remove(gameHandlers.getLastCreated());
        gameRegistry.updateGameMultiGauge();

        assertTrue(meterRegistry.find("faf.games.active").gauges().isEmpty());
    }

    @Singleton
    static class TestMeterRegistry extends SimpleMeterRegistry {}
}
