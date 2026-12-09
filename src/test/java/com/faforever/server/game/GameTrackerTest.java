package com.faforever.server.game;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.RatingRange;
import com.faforever.server.game.dto.Visibility;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.GameInfoWithFilter;
import com.faforever.server.player.PlayerGameFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@NullMarked
@QuarkusComponentTest
class GameTrackerTest {

    private static final int MAX_GAME_ID = 100;
    private static final long HOST_SESSION_ID = 10;
    private static final long PLAYER_SESSION_ID = 20;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final GamePlayer PLAYER = new GamePlayer(2, "player");
    private static final String TITLE = "title";
    private static final String MAP_NAME = "scmp_007";
    private static final String PASSWORD = "password";

    @Inject
    GameTracker gameTracker;
    @Inject
    GameHandlerFactory gameHandlerFactory;

    @InjectMock
    private GameTrackerRepository gameTrackerRepository;
    @InjectMock
    private GameDetailsRepository gameDetailsRepository;
    @InjectMock
    private Emitter<OutboundGameMessage<GameMessage.Server>> outboundEmitter;

    @BeforeEach
    void setUp() {
        when(gameTrackerRepository.findMaxGameId()).thenReturn(Optional.of(MAX_GAME_ID));
    }

    private static GameDetails createGameDetails(GamePlayer host) {
        return new GameDetails(new Visibility.Public(Set.of()), null, new Leaderboard(1, "global"),
                               GameType.PlayerControlled.CUSTOM, new FeaturedMod(1, "faf"), host,
                               new RatingRange(false, null, null));
    }

    private static GameInfo createGameInfo(int uid) {
        return new GameInfo(uid, "Game " + uid, HOST.name(), GameType.PlayerControlled.CUSTOM, 8, 1,
                            GameVisibility.PUBLIC,
                            false, GameStatus.OPEN, "faf", "global", Map.of(), MAP_NAME, Instant.EPOCH, null, null,
                            null, false, Map.of(), Set.of());
    }

    private static PlayerLaunchDetails launchDetails(long sessionId, GamePlayer player) {
        return new PlayerLaunchDetails.Manual(sessionId, player);
    }

    private static InboundGPGMessage<GPGMessage.Client> gpgMessage(int playerId) {
        return new InboundGPGMessage<>(PLAYER_SESSION_ID, playerId,
                                       new GPGMessage.Wrapped<>(new GPGMessage.Chat("hello")));
    }

    private static GameTracker.PlayerGameState playing(GameHandler gameHandler) {
        return new GameTracker.PlayerGameState.Playing(gameHandler);
    }

    @Test
    void testNextGameIdStartsAfterMaxGameId() {
        assertEquals(MAX_GAME_ID + 1, gameTracker.nextGameId());
        assertEquals(MAX_GAME_ID + 2, gameTracker.nextGameId());
    }

    @Test
    void testHostGame() {
        GameDetails gameDetails = createGameDetails(HOST);

        gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, gameDetails, "");

        GameHandler gameHandler = gameHandlerFactory.getLastCreated();
        verify(gameHandler).initializeDetails(MAX_GAME_ID + 1, TITLE, MAP_NAME, gameDetails);
        verify(gameHandler).launch(launchDetails(HOST_SESSION_ID, HOST));
        assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
    }

    @Test
    void testHostGameAssignsIncreasingGameIds() {
        gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), "");
        GameHandler hostHandler = gameHandlerFactory.getLastCreated();
        gameTracker.hostGame(PLAYER_SESSION_ID, TITLE, MAP_NAME, createGameDetails(PLAYER), "");
        GameHandler playerHandler = gameHandlerFactory.getLastCreated();

        verify(hostHandler).initializeDetails(MAX_GAME_ID + 1, TITLE, MAP_NAME, createGameDetails(HOST));
        verify(playerHandler).initializeDetails(MAX_GAME_ID + 2, TITLE, MAP_NAME, createGameDetails(PLAYER));
        assertEquals(Map.of(HOST.id(), playing(hostHandler), PLAYER.id(), playing(playerHandler)),
                     gameTracker.getPlayerGameStateMap());
    }

    @Test
    void testJoinGameNoSuchGame() {
        int gameId = MAX_GAME_ID + 1;

        gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, "");

        verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                    new GameMessage.GameJoinFailed("host_left_game",
                                                                                                   gameId)));
    }

    @Test
    void testRestoreConnectionToMissingGame() {
        gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, PLAYER.id(), MAX_GAME_ID + 1);

        assertFalse(gameTracker.getPlayerGameStateMap().containsKey(PLAYER.id()));
    }

    @Test
    void testGetActiveGamesNoGames() {
        assertThat(gameTracker.getActiveGames(), empty());
    }

    @Nested
    class WithHostedGame {

        private int gameId;
        private GameHandler gameHandler;

        @BeforeEach
        void setUp() {
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), "");
            gameHandler = gameHandlerFactory.getLastCreated();
            gameId = gameHandler.getGameId();
        }

        private void allowJoin(@Nullable String password) {
            when(gameHandler.isJoinable()).thenReturn(true);
            when(gameHandler.passwordMatches(password)).thenReturn(true);
            when(gameHandler.isVisibleToPlayer(PLAYER)).thenReturn(true);
        }

        @Test
        void testHostGameWhileAlreadyInGameDoesNotCreateSecondGame() {
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), "");

            assertEquals(1, gameHandlerFactory.getCreatedCount());
        }

        @Test
        void testJoinGame() {
            allowJoin(PASSWORD);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, PASSWORD, "");

            verify(gameHandler).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
            verifyNoInteractions(outboundEmitter);
            assertEquals(Map.of(HOST.id(), playing(gameHandler), PLAYER.id(), playing(gameHandler)),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testJoinGameNotJoinable() {
            when(gameHandler.isJoinable()).thenReturn(false);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, "");

            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed(
                                                                                "game_not_ready", gameId)));
            verify(gameHandler, never()).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
        }

        @Test
        void testJoinGameBadPassword() {
            when(gameHandler.isJoinable()).thenReturn(true);
            when(gameHandler.passwordMatches(PASSWORD)).thenReturn(false);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, PASSWORD, "");

            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed("bad_password",
                                                                                                       gameId)));
            verify(gameHandler, never()).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
        }

        @Test
        void testJoinGameNotVisible() {
            when(gameHandler.isJoinable()).thenReturn(true);
            when(gameHandler.passwordMatches(null)).thenReturn(true);
            when(gameHandler.isVisibleToPlayer(PLAYER)).thenReturn(false);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, "");

            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed("not_eligible",
                                                                                                       gameId)));
            verify(gameHandler, never()).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
        }

        @Test
        void testHandleGPGMessage() {
            InboundGPGMessage<GPGMessage.Client> message = gpgMessage(HOST.id());

            gameTracker.handleGPGMessage(message);

            verify(gameHandler).accept(message);
        }

        @Test
        void testHandleGPGMessageFromJoinedPlayer() {
            allowJoin(null);
            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, "");
            InboundGPGMessage<GPGMessage.Client> message = gpgMessage(PLAYER.id());

            gameTracker.handleGPGMessage(message);

            verify(gameHandler).accept(message);
        }

        @Test
        void testHandleGPGMessagePlayerNotInGame() {
            InboundGPGMessage<GPGMessage.Client> message = gpgMessage(PLAYER.id());
            gameTracker.handleGPGMessage(message);

            verify(gameHandler, never()).accept(message);
        }

        @Test
        void testOnSessionGoneMarksPlayerDisconnected() {
            gameTracker.onSessionGone(HOST_SESSION_ID, HOST.id());

            verify(gameDetailsRepository).evictPlayerFromCache(HOST.id());
            verify(gameHandler).markPlayerDisconnected(HOST_SESSION_ID, HOST.id());
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testOnSessionGonePlayerNotInGame() {
            gameTracker.onSessionGone(PLAYER_SESSION_ID, PLAYER.id());

            verify(gameDetailsRepository).evictPlayerFromCache(PLAYER.id());
            verify(gameHandler, never()).markPlayerDisconnected(anyLong(), anyInt());
        }

        @Test
        void testGetActiveGames() {
            GameInfoWithFilter gameInfo = new GameInfoWithFilter(createGameInfo(gameId),
                                                                 PlayerGameFilter.VISIBLE_TO_ALL);
            when(gameHandler.createGameInfo()).thenReturn(gameInfo);

            assertThat(gameTracker.getActiveGames(), contains(gameInfo));
        }

        @Test
        void testGetActiveGamesFiltersNullGameInfo() {
            when(gameHandler.createGameInfo()).thenReturn(null);

            assertThat(gameTracker.getActiveGames(), empty());
        }

        @Test
        void testGetActiveGamesMultipleGames() {
            gameTracker.hostGame(PLAYER_SESSION_ID, TITLE, MAP_NAME, createGameDetails(PLAYER), "");
            GameHandler otherHandler = gameHandlerFactory.getLastCreated();
            GameInfoWithFilter gameInfo = new GameInfoWithFilter(createGameInfo(gameId),
                                                                 PlayerGameFilter.VISIBLE_TO_ALL);
            GameInfoWithFilter otherGameInfo = new GameInfoWithFilter(createGameInfo(gameId + 1),
                                                                      PlayerGameFilter.VISIBLE_TO_ALL);
            when(gameHandler.createGameInfo()).thenReturn(gameInfo);
            when(otherHandler.createGameInfo()).thenReturn(otherGameInfo);

            assertThat(gameTracker.getActiveGames(), containsInAnyOrder(gameInfo, otherGameInfo));
        }

        @Test
        void testRemoveConnectionToGame() {
            gameTracker.removeConnectionToGame(HOST.id(), gameHandler);

            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
            gameTracker.handleGPGMessage(gpgMessage(HOST.id()));
            verify(gameHandler, never()).accept(any());
        }

        @Test
        void testRemoveConnectionToGameDifferentHandler() {
            GameHandler otherHandler = Mockito.mock(GameHandler.class);

            gameTracker.removeConnectionToGame(HOST.id(), otherHandler);

            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRemoveConnectionAllowsHostingAgain() {
            gameTracker.removeConnectionToGame(HOST.id(), gameHandler);

            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), "");

            assertEquals(2, gameHandlerFactory.getCreatedCount());
        }

        @Test
        void testRemoveGame() {
            gameTracker.removeGame(gameHandler);

            assertTrue(gameHandlerFactory.wasDestroyed(gameHandler));
            assertThat(gameTracker.getActiveGames(), empty());

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, "");
            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed(
                                                                                "host_left_game", gameId)));
        }

        @Test
        void testRemoveGameNotTracked() {
            GameHandler otherHandler = Mockito.mock(GameHandler.class);
            when(otherHandler.getGameId()).thenReturn(gameId);

            gameTracker.removeGame(otherHandler);

            assertFalse(gameHandlerFactory.wasDestroyed(otherHandler));
            assertFalse(gameHandlerFactory.wasDestroyed(gameHandler));
        }

        @Test
        void testRestoreConnectionToGame() {
            gameTracker.removeConnectionToGame(HOST.id(), gameHandler);
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());

            when(gameHandler.updatePlayerSession(HOST.id(), PLAYER_SESSION_ID)).thenReturn(true);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionToGameFailed() {
            gameTracker.removeConnectionToGame(HOST.id(), gameHandler);
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());

            when(gameHandler.updatePlayerSession(HOST.id(), PLAYER_SESSION_ID)).thenReturn(false);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionToGamePlayerNotInGame() {
            when(gameHandler.updatePlayerSession(HOST.id(), PLAYER_SESSION_ID)).thenReturn(false);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, PLAYER.id(), gameId);

            verify(gameHandler).updatePlayerSession(PLAYER.id(), PLAYER_SESSION_ID);
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionToGamePlayerInDifferentGame() {
            gameTracker.hostGame(PLAYER_SESSION_ID, TITLE, MAP_NAME, createGameDetails(PLAYER), "");
            GameHandler otherHandler = gameHandlerFactory.getLastCreated();

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, PLAYER.id(), gameId);

            verify(gameHandler, never()).updatePlayerSession(anyInt(), anyLong());
            verify(otherHandler, never()).updatePlayerSession(anyInt(), anyLong());
        }

        @Test
        void testRestoreConnectionToRemovedGame() {
            gameTracker.removeGame(gameHandler);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler, never()).updatePlayerSession(anyInt(), anyLong());
        }
    }

    @ApplicationScoped
    static class TestMeterRegistry extends SimpleMeterRegistry {}

    @Singleton
    static class GameHandlerFactory {

        private final List<GameHandler> created = Collections.synchronizedList(new ArrayList<>());
        private final Set<GameHandler> destroyed = ConcurrentHashMap.newKeySet();

        GameHandler getLastCreated() {
            return created.getLast();
        }

        int getCreatedCount() {
            return created.size();
        }

        boolean wasDestroyed(GameHandler gameHandler) {
            return destroyed.contains(gameHandler);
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
            when(gameHandler.launch(any())).thenReturn(true);
            created.add(gameHandler);
            return gameHandler;
        }

        void dispose(@Disposes GameHandler gameHandler) {
            destroyed.add(gameHandler);
        }
    }
}
