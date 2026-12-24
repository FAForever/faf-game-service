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
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.game.instance.GameHandlerFactory;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.player.dto.LeaderboardRating;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
    private static final FeaturedMod FAF_MOD = new FeaturedMod(1, "faf");

    @Inject
    GameRegistry gameRegistry;
    @InjectMock
    GameHandlerFactory gameHandlerFactory;
    @InjectMock
    GameMetrics gameMetrics;

    @InjectMock
    GameRegistryRepository gameRegistryRepository;
    @InjectMock
    Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter;

    private final List<GameHandler> createdGameHandlers = new ArrayList<>();

    /// Each created or restored handler is a mock reporting the game id and details it was created with.
    @BeforeEach
    void setUp() {
        when(gameRegistryRepository.findMaxGameId()).thenReturn(Optional.of(MAX_GAME_ID));
        when(gameHandlerFactory.create(anyInt(), any(), any(), any())).thenAnswer(
                invocation -> mockGameHandler(invocation.getArgument(0), invocation.getArgument(3)));
        when(gameHandlerFactory.createServiceGame(anyInt(), any(), any())).thenAnswer(
                invocation -> mockGameHandler(invocation.getArgument(0), invocation.getArgument(2)));
        when(gameHandlerFactory.restore(any())).thenAnswer(invocation -> mockRestoredGameHandler(
                invocation.getArgument(0)));
    }

    private GameHandler mockRestoredGameHandler(GameSnapshot snapshot) {
        return mockGameHandler(snapshot.gameId(), snapshot.details().toGameDetails());
    }

    private GameHandler mockGameHandler(int gameId, GameDetails details) {
        GameHandler gameHandler = mock(GameHandler.class);
        when(gameHandler.getGameId()).thenReturn(gameId);
        when(gameHandler.getDetails()).thenReturn(details);
        createdGameHandlers.add(gameHandler);
        return gameHandler;
    }

    private GameHandler lastCreated() {
        return createdGameHandlers.getLast();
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
        when(gameHandler.getGameInfoVisibleTo(anyInt(), any())).thenReturn(visible ? gameInfo : null);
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

    @Test
    void testCreate() {
        GameHandler gameHandler = create();

        assertSame(lastCreated(), gameHandler);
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

    @Test
    void testCreateServiceGame() {
        ServiceGameRequest request = new ServiceGameRequest("request", TITLE, MAP_NAME,
                                                            new GameType.ServiceControlled("matchmaker"), Map.of(),
                                                            GLOBAL.id(), FAF_MOD.id(), HOST.id(), List.of());
        create();

        GameHandler gameHandler = gameRegistry.createServiceGame(request, gameDetails(GLOBAL));

        verify(gameHandlerFactory).createServiceGame(MAX_GAME_ID + 2, request, gameDetails(GLOBAL));
        assertSame(lastCreated(), gameHandler);
        assertSame(gameHandler, gameRegistry.get(MAX_GAME_ID + 2));
    }

    private static GameSnapshot snapshot(int gameId) {
        GameSnapshot snapshot = GameSnapshotSerializationTest.SNAPSHOT;
        return new GameSnapshot(gameId, snapshot.state(), snapshot.hostedAt(), snapshot.launchedAt(),
                                snapshot.details(), snapshot.players(),
                                snapshot.settings(), snapshot.results(), snapshot.peerConnections());
    }

    @Test
    void testRestore() {
        GameSnapshot snapshot = snapshot(MAX_GAME_ID + 5);

        GameHandler gameHandler = gameRegistry.restore(snapshot);

        assertSame(lastCreated(), gameHandler);
        assertEquals(MAX_GAME_ID + 5, gameHandler.getGameId());
        assertEquals(snapshot.details().toGameDetails(), gameHandler.getDetails());
        assertSame(gameHandler, gameRegistry.get(MAX_GAME_ID + 5));
        verify(gameHandlerFactory).restore(snapshot);
        verify(gameHandlerFactory, never()).destroy(any());
    }

    /// The game closes while restoring, before the registry holds it, so its closed event finds nothing to remove.
    @Test
    void testGameClosedWhileRestoringIsRemoved() {
        doAnswer(invocation -> {
            GameHandler gameHandler = mockRestoredGameHandler(invocation.getArgument(0));
            when(gameHandler.getState()).thenReturn(GameHandlerState.ENDED);
            close(gameHandler.getGameId());
            return gameHandler;
        }).when(gameHandlerFactory).restore(any());

        GameHandler gameHandler = gameRegistry.restore(snapshot(MAX_GAME_ID + 5));

        verify(gameHandlerFactory).destroy(gameHandler);
        assertFalse(gameRegistry.contains(MAX_GAME_ID + 5));
    }

    /// The game closes once the registry holds it, so its closed event already removed and destroyed it.
    @Test
    void testGameClosedAfterRegisteringIsDestroyedOnce() {
        doAnswer(invocation -> {
            GameHandler gameHandler = mockRestoredGameHandler(invocation.getArgument(0));
            when(gameHandler.getState()).thenAnswer(_ -> {
                close(gameHandler.getGameId());
                return GameHandlerState.ENDED;
            });
            return gameHandler;
        }).when(gameHandlerFactory).restore(any());

        GameHandler gameHandler = gameRegistry.restore(snapshot(MAX_GAME_ID + 5));

        verify(gameHandlerFactory).destroy(gameHandler);
        assertFalse(gameRegistry.contains(MAX_GAME_ID + 5));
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
    void testGetUnknownGame() {
        assertNull(gameRegistry.get(MAX_GAME_ID + 1));
        assertFalse(gameRegistry.contains(MAX_GAME_ID + 1));
    }

    @Test
    void testClosedGameIsRemovedAndDestroyed() {
        GameHandler gameHandler = create();

        close(MAX_GAME_ID + 1);

        verify(gameHandlerFactory).destroy(gameHandler);
        assertNull(gameRegistry.get(MAX_GAME_ID + 1));
        assertFalse(gameRegistry.contains(MAX_GAME_ID + 1));
    }

    @Test
    void testFinishedGameIsRemovedAndDestroyed() {
        GameHandler gameHandler = create();

        gameRegistry.onGameClosed(new GameLifecycleEvent.Finished(MAX_GAME_ID + 1, gameDetails(GLOBAL), Instant.EPOCH,
                                                                  new GameFinishStats(new GameOutcomeStats.NonCoop(
                                                                          GameValidity.VALID, Set.of()), Map.of())));

        verify(gameHandlerFactory).destroy(gameHandler);
        assertNull(gameRegistry.get(MAX_GAME_ID + 1));
    }

    @Test
    void testClosingTwiceDestroysOnce() {
        GameHandler gameHandler = create();

        close(MAX_GAME_ID + 1);
        close(MAX_GAME_ID + 1);

        verify(gameHandlerFactory).destroy(gameHandler);
    }

    @Test
    void testClosingUnknownGameLeavesOthers() {
        GameHandler gameHandler = create();

        close(MAX_GAME_ID + 2);

        verify(gameHandlerFactory, never()).destroy(any());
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
        when(gameHandler.getGameInfoVisibleTo(eq(PLAYER_ID), any())).thenAnswer(invocation -> {
            Function<Leaderboard, LeaderboardRating> ratingFunction = invocation.getArgument(1);
            return rating.equals(ratingFunction.apply(GLOBAL)) ? gameInfo(MAX_GAME_ID + 1) : null;
        });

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
    void testUpdateGameMultiGaugeReportsActiveGames() {
        GameHandler first = create();
        GameHandler second = create();

        gameRegistry.updateGameMultiGauge();

        verify(gameMetrics).updateActiveGames(argThat(games -> games.size() == 2 && games.containsAll(
                List.of(first, second))));
    }

    @Test
    void testUpdateGameMultiGaugeExcludesClosedGames() {
        create();
        close(MAX_GAME_ID + 1);

        gameRegistry.updateGameMultiGauge();

        verify(gameMetrics).updateActiveGames(List.of());
    }
}
