package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.dto.LeaderboardRating;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
class GameRegistryTest {

    private static final int MAX_GAME_ID = 100;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final int PLAYER_ID = 2;
    private static final long SESSION_ID = 20;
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
    @InjectMock
    Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter;

    @BeforeEach
    void setUp() {
        when(gameRegistryRepository.findMaxGameId()).thenReturn(Optional.of(MAX_GAME_ID));
    }

    private static GameDetails gameDetails(Leaderboard leaderboard) {
        return new GameDetails(new Visibility.Public(Set.of()), null, leaderboard, GameType.PlayerControlled.CUSTOM,
                               FAF_MOD, HOST, new RatingRange(false, null, null));
    }

    private static GameInfo gameInfo(int gameId) {
        return new GameInfo(gameId, "Game " + gameId, HOST.name(), GameType.PlayerControlled.CUSTOM, 8, 1,
                            GameVisibility.PUBLIC, false, GameStatus.OPEN, "faf", "global", Map.of(), MAP_NAME,
                            Instant.EPOCH, null, null, null, false, Map.of(), Set.of());
    }

    /// Creates a game that reports `gameInfo` and is visible to a player only when `visible`.
    private GameHandler createListed(GameInfo gameInfo, boolean visible) {
        GameHandler gameHandler = create();
        when(gameHandler.getGameInfo()).thenReturn(gameInfo);
        when(gameHandler.isVisibleToPlayer(anyInt(), any())).thenReturn(visible);
        return gameHandler;
    }

    private void close(int gameId) {
        gameRegistry.onGameClosed(new GameLifecycleEvent.Cancelled(gameId, Set.of()));
    }

    private void newSession() {
        gameRegistry.onPlayerNewSession(new PlayerSessionLifecycleEvent.New(PLAYER_ID, SESSION_ID, Map.of()));
    }

    private void verifyGamesSent(GameInfo... gameInfos) {
        verify(outboundEmitter).send(
                OutboundGameMessage.forSession(SESSION_ID, new GameMessage.GameInfoList(Set.of(gameInfos))));
    }

    private GameHandler create() {
        return gameRegistry.create(TITLE, MAP_NAME, gameDetails(GLOBAL));
    }

    /// Creates a game whose handler reports `state` and `leaderboard` to the gauge.
    private void createForGauge(GameHandlerState state, Leaderboard leaderboard) {
        GameHandler gameHandler = create();
        when(gameHandler.getState()).thenReturn(state);
        when(gameHandler.getDetails()).thenReturn(gameDetails(leaderboard));
    }

    private double activeGames(GameHandlerState state, Leaderboard leaderboard) {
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
        assertEquals(MAX_GAME_ID + 1, gameHandler.getGameId());
        assertEquals(gameDetails(GLOBAL), gameHandler.getDetails());
        assertSame(gameHandler, gameRegistry.get(MAX_GAME_ID + 1));
        assertTrue(gameRegistry.contains(MAX_GAME_ID + 1));
    }

    @Test
    void testCreateAssignsIncreasingGameIds() {
        GameHandler first = create();
        GameHandler second = create();

        assertEquals(MAX_GAME_ID + 1, first.getGameId());
        assertEquals(MAX_GAME_ID + 2, second.getGameId());
        assertSame(first, gameRegistry.get(MAX_GAME_ID + 1));
        assertSame(second, gameRegistry.get(MAX_GAME_ID + 2));
    }

    private static GameSnapshot snapshot(int gameId) {
        GameSnapshot snapshot = GameSnapshotSerializationTest.SNAPSHOT;
        return new GameSnapshot(gameId, snapshot.state(), snapshot.hostedAt(), snapshot.launchedAt(),
                                snapshot.details(), snapshot.players(),
                                snapshot.settings(), snapshot.results());
    }

    @Test
    void testRestore() {
        GameSnapshot snapshot = snapshot(MAX_GAME_ID + 5);

        GameHandler gameHandler = gameRegistry.restore(snapshot);

        assertSame(gameHandlers.getLastCreated(), gameHandler);
        assertEquals(MAX_GAME_ID + 5, gameHandler.getGameId());
        assertEquals(snapshot.details().toGameDetails(), gameHandler.getDetails());
        assertSame(gameHandler, gameRegistry.get(MAX_GAME_ID + 5));
        verify(gameHandler).restore(snapshot);
    }

    @Test
    void testCreateAfterRestoreAssignsHigherGameIds() {
        gameRegistry.restore(snapshot(MAX_GAME_ID + 5));
        gameRegistry.restore(snapshot(MAX_GAME_ID - 5));

        assertEquals(MAX_GAME_ID + 6, create().getGameId());
    }

    @Test
    void testRestoreExistingGameFails() {
        gameRegistry.restore(snapshot(MAX_GAME_ID + 5));

        assertThrows(IllegalStateException.class, () -> gameRegistry.restore(snapshot(MAX_GAME_ID + 5)));
    }

    @Test
    void testGameIdsStartAfterOneWithoutExistingGames() {
        when(gameRegistryRepository.findMaxGameId()).thenReturn(Optional.empty());

        GameHandler gameHandler = create();

        assertEquals(2, gameHandler.getGameId());
    }

    @Test
    void testGameSetupOnlyAvailableWhileCreatingGame() {
        IllegalStateException exception = assertThrows(IllegalStateException.class, GameRegistry::gameSetup);

        assertEquals("GameSetup can only be injected while a game is being created", exception.getMessage());
    }

    @Test
    void testGetUnknownGame() {
        assertNull(gameRegistry.get(MAX_GAME_ID + 1));
        assertFalse(gameRegistry.contains(MAX_GAME_ID + 1));
    }

    @Test
    void testClosedGameIsRemovedAndDestroyed() {
        GameHandler gameHandler = create();

        close(MAX_GAME_ID + 1);

        assertTrue(gameHandlers.wasDestroyed(gameHandler));
        assertNull(gameRegistry.get(MAX_GAME_ID + 1));
        assertFalse(gameRegistry.contains(MAX_GAME_ID + 1));
    }

    @Test
    void testFinishedGameIsRemovedAndDestroyed() {
        GameHandler gameHandler = create();

        gameRegistry.onGameClosed(new GameLifecycleEvent.Finished(MAX_GAME_ID + 1, gameDetails(GLOBAL), Instant.EPOCH,
                                                                  new GameFinishStats(new GameOutcomeStats.NonCoop(
                                                                          GameValidity.VALID, Set.of()), Map.of())));

        assertTrue(gameHandlers.wasDestroyed(gameHandler));
        assertNull(gameRegistry.get(MAX_GAME_ID + 1));
    }

    @Test
    void testClosingTwiceDestroysOnce() {
        GameHandler gameHandler = create();

        close(MAX_GAME_ID + 1);
        close(MAX_GAME_ID + 1);

        assertEquals(1, gameHandlers.getDestroyedCount(gameHandler));
    }

    @Test
    void testClosingUnknownGameLeavesOthers() {
        GameHandler gameHandler = create();

        close(MAX_GAME_ID + 2);

        assertFalse(gameHandlers.wasDestroyed(gameHandler));
        assertSame(gameHandler, gameRegistry.get(MAX_GAME_ID + 1));
    }

    @Test
    void testNewSessionWithoutGamesGetsEmptyList() {
        newSession();

        verifyGamesSent();
    }

    @Test
    void testNewSessionGetsVisibleGames() {
        createListed(gameInfo(MAX_GAME_ID + 1), true);
        createListed(gameInfo(MAX_GAME_ID + 2), true);

        newSession();

        verifyGamesSent(gameInfo(MAX_GAME_ID + 1), gameInfo(MAX_GAME_ID + 2));
    }

    @Test
    void testNewSessionSkipsHiddenGames() {
        createListed(gameInfo(MAX_GAME_ID + 1), true);
        createListed(gameInfo(MAX_GAME_ID + 2), false);

        newSession();

        verifyGamesSent(gameInfo(MAX_GAME_ID + 1));
    }

    @Test
    void testNewSessionChecksVisibilityWithInitialRatings() {
        LeaderboardRating rating = new LeaderboardRating(GLOBAL.id(), 1500, 50);
        GameHandler gameHandler = createListed(gameInfo(MAX_GAME_ID + 1), true);
        when(gameHandler.isVisibleToPlayer(eq(PLAYER_ID), any())).thenAnswer(invocation -> rating.equals(
                invocation.<Function<Leaderboard, LeaderboardRating>>getArgument(1).apply(GLOBAL)));

        gameRegistry.onPlayerNewSession(
                new PlayerSessionLifecycleEvent.New(PLAYER_ID, SESSION_ID, Map.of(GLOBAL.id(), rating)));

        verifyGamesSent(gameInfo(MAX_GAME_ID + 1));
    }

    @Test
    void testNewSessionExcludesClosedGames() {
        createListed(gameInfo(MAX_GAME_ID + 1), true);
        close(MAX_GAME_ID + 1);

        newSession();

        verifyGamesSent();
    }

    @Test
    void testUpdateGameMultiGaugeGroupsGames() {
        createForGauge(GameHandlerState.LOBBY, GLOBAL);
        createForGauge(GameHandlerState.LOBBY, GLOBAL);
        createForGauge(GameHandlerState.LIVE, GLOBAL);
        createForGauge(GameHandlerState.LIVE, LADDER);

        gameRegistry.updateGameMultiGauge();

        assertEquals(2, activeGames(GameHandlerState.LOBBY, GLOBAL));
        assertEquals(1, activeGames(GameHandlerState.LIVE, GLOBAL));
        assertEquals(1, activeGames(GameHandlerState.LIVE, LADDER));
    }

    @Test
    void testUpdateGameMultiGaugeDropsRowsWithoutGames() {
        createForGauge(GameHandlerState.LOBBY, GLOBAL);
        gameRegistry.updateGameMultiGauge();

        close(MAX_GAME_ID + 1);
        gameRegistry.updateGameMultiGauge();

        assertTrue(meterRegistry.find("faf.games.active").gauges().isEmpty());
    }

    @Singleton
    static class TestMeterRegistry extends SimpleMeterRegistry {}

    /// Produces mocked [GameHandler]s, recording which handlers were created and destroyed. Each handler reports the
    /// game id and details of the [GameSetup] it was created with.
    @Singleton
    static class MockGameHandlers {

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
}
