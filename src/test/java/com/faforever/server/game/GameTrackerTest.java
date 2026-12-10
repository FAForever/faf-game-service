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
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.message.service.PlayerLockRequest;
import com.faforever.server.message.service.PlayerLockResponse;
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.message.service.ServiceGameResponse;
import com.faforever.server.player.GameInfoWithFilter;
import com.faforever.server.player.PlayerGameFilter;
import com.faforever.server.testutil.ManualInstantSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import io.smallrye.reactive.messaging.rabbitmq.OutgoingRabbitMQMetadata;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.everyItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
    private static final Duration LOCK_DURATION = Duration.ofSeconds(30);
    private static final GameType.ServiceControlled MATCHMAKER = new GameType.ServiceControlled("matchmaker");
    private static final GameType.ServiceControlled TOURNAMENT = new GameType.ServiceControlled("tournament");
    private static final Leaderboard GLOBAL = new Leaderboard(2, "global");
    private static final FeaturedMod FAF_MOD = new FeaturedMod(6, "faf");
    private static final Map<String, String> GAME_OPTIONS = Map.of("Share", "ShareUntilDeath");
    private static final String SERVICE_REQUEST_ID = "service-request";
    private static final String REQUEST_ID = "request";

    @Inject
    GameTracker gameTracker;
    @Inject
    GameHandlerFactory gameHandlerFactory;
    @Inject
    ManualInstantSource instantSource;

    @InjectMock
    private GameTrackerRepository gameTrackerRepository;
    @InjectMock
    private GameDetailsRepository gameDetailsRepository;
    @InjectMock
    private Emitter<OutboundGameMessage<GameMessage.Server>> outboundEmitter;

    @BeforeEach
    void setUp() {
        when(gameTrackerRepository.findMaxGameId()).thenReturn(Optional.of(MAX_GAME_ID));
        when(gameDetailsRepository.loadLeaderboard(GLOBAL.id())).thenReturn(GLOBAL);
        when(gameDetailsRepository.loadFeaturedMod(FAF_MOD.id())).thenReturn(FAF_MOD);
        when(gameDetailsRepository.loadPlayers(any())).thenAnswer(invocation -> {
            Collection<Integer> playerIds = invocation.getArgument(0);
            return Stream.of(HOST, PLAYER).filter(player -> playerIds.contains(player.id())).toList();
        });
    }

    private static GameDetails createGameDetails(GamePlayer host) {
        return new GameDetails(new Visibility.Public(Set.of()), null, new Leaderboard(1, "global"),
                               GameType.PlayerControlled.CUSTOM, new FeaturedMod(1, "faf"), host,
                               new RatingRange(false, null, null));
    }

    private static GameInfo createGameInfo(int uid) {
        return new GameInfo(uid, "Game " + uid, HOST.name(), GameType.PlayerControlled.CUSTOM, 8, 1,
                            GameVisibility.PUBLIC, false, GameStatus.OPEN, "faf", "global", Map.of(), MAP_NAME,
                            Instant.EPOCH, null, null, null, false, Map.of(), Set.of());
    }

    private static PlayerLaunchDetails launchDetails(long sessionId, GamePlayer player) {
        return new PlayerLaunchDetails.Manual(sessionId, player);
    }

    private static InboundGPGMessage<GPGMessage.Client> gpgMessage(int playerId) {
        return new InboundGPGMessage<>(PLAYER_SESSION_ID, playerId,
                                       new GPGMessage.Wrapped<>(new GPGMessage.Chat("hello")));
    }

    private static GameTracker.PlayerGameState playing(GameHandler gameHandler) {
        return new GameTracker.PlayerGameState.Playing(gameHandler.getGameId());
    }

    private static GameTracker.PlayerGameState locked(GameType.ServiceControlled gameType, Instant expirationTime) {
        return new GameTracker.PlayerGameState.Locked(gameType, expirationTime);
    }

    private static GameTracker.PlayerGameState serviceLaunching() {
        return new GameTracker.PlayerGameState.Launching(new GameTracker.LaunchId.Service(
                GameTrackerTest.SERVICE_REQUEST_ID));
    }

    private static long sessionId(GamePlayer player) {
        return player.equals(HOST) ? HOST_SESSION_ID : PLAYER_SESSION_ID;
    }

    private static String routingKey(Message<?> message) {
        return message.getMetadata(OutgoingRabbitMQMetadata.class).orElseThrow().getRoutingKey();
    }

    private Message<PlayerLockResponse> acquireLock(GamePlayer player, GameType.ServiceControlled gameType) {
        return gameTracker.handlePlayerLockRequest(Message.of(
                new PlayerLockRequest("lock-request", player.id(), gameType,
                                      new PlayerLockRequest.Action.Acquire(LOCK_DURATION))));
    }

    private Message<PlayerLockResponse> releaseLock(GamePlayer player, GameType.ServiceControlled gameType) {
        return gameTracker.handlePlayerLockRequest(Message.of(
                new PlayerLockRequest("lock-request", player.id(), gameType, new PlayerLockRequest.Action.Release())));
    }

    private static ServiceGameRequest serviceGameRequest(GamePlayer... players) {
        List<ServiceGameRequest.LaunchParameters> launchParameters = new ArrayList<>();
        for (int i = 0; i < players.length; i++) {
            launchParameters.add(
                    new ServiceGameRequest.LaunchParameters(sessionId(players[i]), players[i].id(), i + 1, i + 2,
                                                            Faction.UEF));
        }
        return new ServiceGameRequest(SERVICE_REQUEST_ID, TITLE, MAP_NAME, GameTrackerTest.MATCHMAKER, GAME_OPTIONS,
                                      GLOBAL.id(),
                                      FAF_MOD.id(), players[0].id(), launchParameters);
    }

    private static PlayerLaunchDetails automaticLaunchDetails(GamePlayer player, int index, int playerCount) {
        return new PlayerLaunchDetails.Automatic(sessionId(player), player, GAME_OPTIONS, index + 1, playerCount,
                                                 index + 2, Faction.UEF);
    }

    private static GameDetails serviceGameDetails() {
        return new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL, GameTrackerTest.MATCHMAKER, FAF_MOD, HOST,
                               new RatingRange(false, null, null));
    }

    @Test
    void testHostGame() {
        GameDetails gameDetails = createGameDetails(HOST);

        gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, gameDetails, REQUEST_ID);

        GameHandler gameHandler = gameHandlerFactory.getLastCreated();
        verify(gameHandler).initializeDetails(MAX_GAME_ID + 1, TITLE, MAP_NAME, gameDetails);
        verify(gameHandler).launch(launchDetails(HOST_SESSION_ID, HOST));
        assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
    }

    @Test
    void testHostGameAssignsIncreasingGameIds() {
        gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);
        GameHandler hostHandler = gameHandlerFactory.getLastCreated();
        gameTracker.hostGame(PLAYER_SESSION_ID, TITLE, MAP_NAME, createGameDetails(PLAYER), REQUEST_ID);
        GameHandler playerHandler = gameHandlerFactory.getLastCreated();

        verify(hostHandler).initializeDetails(MAX_GAME_ID + 1, TITLE, MAP_NAME, createGameDetails(HOST));
        verify(playerHandler).initializeDetails(MAX_GAME_ID + 2, TITLE, MAP_NAME, createGameDetails(PLAYER));
        assertEquals(Map.of(HOST.id(), playing(hostHandler), PLAYER.id(), playing(playerHandler)),
                     gameTracker.getPlayerGameStateMap());
    }

    @Test
    void testHostGameLaunchFailureClosesGame() {
        gameHandlerFactory.failLaunches();

        gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);

        verify(gameHandlerFactory.getLastCreated()).closeGame();
        assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
    }

    @Test
    void testJoinGameNoSuchGame() {
        int gameId = MAX_GAME_ID + 1;

        gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, REQUEST_ID);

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
    void testRemoveConnectionToGamePlayerWithoutState() {
        gameTracker.removeConnectionToGame(PLAYER.id(), MAX_GAME_ID + 1);

        assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
    }

    @Test
    void testRemoveConnectionToGameKeepsLock() {
        acquireLock(PLAYER, MATCHMAKER);

        gameTracker.removeConnectionToGame(PLAYER.id(), MAX_GAME_ID + 1);

        assertEquals(Map.of(PLAYER.id(), locked(MATCHMAKER, instantSource.instant().plus(LOCK_DURATION))),
                     gameTracker.getPlayerGameStateMap());
    }

    @Test
    void testRemoveConnectionToGameKeepsLaunchingState() {
        gameTracker.handleServiceLaunchRequest(Message.of(serviceGameRequest(PLAYER)));

        gameTracker.removeConnectionToGame(PLAYER.id(), MAX_GAME_ID + 1);

        assertEquals(Map.of(PLAYER.id(), serviceLaunching()), gameTracker.getPlayerGameStateMap());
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
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);
            gameHandler = gameHandlerFactory.getLastCreated();
            gameId = gameHandler.getGameId();
        }

        private void allowJoin(@Nullable String password) {
            when(gameHandler.isJoinable()).thenReturn(true);
            when(gameHandler.passwordMatches(password)).thenReturn(true);
            when(gameHandler.isVisibleToPlayer(PLAYER)).thenReturn(true);
            when(gameHandler.getDetails()).thenReturn(createGameDetails(HOST));
        }

        @Test
        void testHostGameWhileAlreadyInGameDoesNotCreateSecondGame() {
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);

            assertEquals(1, gameHandlerFactory.getCreatedCount());
        }

        @Test
        void testJoinGame() {
            allowJoin(PASSWORD);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, PASSWORD, REQUEST_ID);

            verify(gameHandler).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
            verifyNoInteractions(outboundEmitter);
            assertEquals(Map.of(HOST.id(), playing(gameHandler), PLAYER.id(), playing(gameHandler)),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testJoinGameLaunchFails() {
            allowJoin(null);
            when(gameHandler.launch(launchDetails(PLAYER_SESSION_ID, PLAYER))).thenReturn(false);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, REQUEST_ID);

            verify(gameHandler).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed(
                                                                                "player_not_ready", gameId)));
            verify(gameHandler, never()).closeGame();
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testJoinGameNotJoinable() {
            when(gameHandler.isJoinable()).thenReturn(false);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, REQUEST_ID);

            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed("game_not_ready",
                                                                                                       gameId)));
            verify(gameHandler, never()).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
        }

        @Test
        void testJoinGameBadPassword() {
            when(gameHandler.isJoinable()).thenReturn(true);
            when(gameHandler.passwordMatches(PASSWORD)).thenReturn(false);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, PASSWORD, REQUEST_ID);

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

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, REQUEST_ID);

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
            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, REQUEST_ID);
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
        void testHandleGPGMessageForRemovedGameRemovesPlayingState() {
            gameTracker.removeGame(gameHandler);
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
            InboundGPGMessage<GPGMessage.Client> message = gpgMessage(HOST.id());

            gameTracker.handleGPGMessage(message);

            verify(gameHandler, never()).accept(message);
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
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
        void testOnSessionGoneForRemovedGame() {
            gameTracker.removeGame(gameHandler);
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());

            gameTracker.onSessionGone(HOST_SESSION_ID, HOST.id());

            verify(gameDetailsRepository).evictPlayerFromCache(HOST.id());
            verify(gameHandler, never()).markPlayerDisconnected(anyLong(), anyInt());
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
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
            gameTracker.hostGame(PLAYER_SESSION_ID, TITLE, MAP_NAME, createGameDetails(PLAYER), REQUEST_ID);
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
            gameTracker.removeConnectionToGame(HOST.id(), gameHandler.getGameId());

            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
            gameTracker.handleGPGMessage(gpgMessage(HOST.id()));
            verify(gameHandler, never()).accept(any());
        }

        @Test
        void testRemoveConnectionToGameDifferentHandler() {
            GameHandler otherHandler = Mockito.mock(GameHandler.class);

            gameTracker.removeConnectionToGame(HOST.id(), otherHandler.getGameId());

            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRemoveConnectionAllowsHostingAgain() {
            gameTracker.removeConnectionToGame(HOST.id(), gameHandler.getGameId());

            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);

            assertEquals(2, gameHandlerFactory.getCreatedCount());
        }

        @Test
        void testRemoveGame() {
            gameTracker.removeGame(gameHandler);

            assertTrue(gameHandlerFactory.wasDestroyed(gameHandler));
            assertThat(gameTracker.getActiveGames(), empty());

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameId, null, REQUEST_ID);
            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed("host_left_game",
                                                                                                       gameId)));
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
            gameTracker.removeConnectionToGame(HOST.id(), gameId);
            when(gameHandler.updatePlayerSession(HOST.id(), PLAYER_SESSION_ID)).thenReturn(true);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler).updatePlayerSession(HOST.id(), PLAYER_SESSION_ID);
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionToGameWhileStillPlaying() {
            when(gameHandler.updatePlayerSession(HOST.id(), PLAYER_SESSION_ID)).thenReturn(true);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler).updatePlayerSession(HOST.id(), PLAYER_SESSION_ID);
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionToGamePlayerNoLongerInGame() {
            gameTracker.removeConnectionToGame(HOST.id(), gameId);
            when(gameHandler.updatePlayerSession(HOST.id(), PLAYER_SESSION_ID)).thenReturn(false);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler).updatePlayerSession(HOST.id(), PLAYER_SESSION_ID);
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionToGamePlayerNotInGame() {
            when(gameHandler.updatePlayerSession(PLAYER.id(), PLAYER_SESSION_ID)).thenReturn(false);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, PLAYER.id(), gameId);

            verify(gameHandler).updatePlayerSession(PLAYER.id(), PLAYER_SESSION_ID);
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionToGamePlayerInDifferentGame() {
            gameTracker.hostGame(PLAYER_SESSION_ID, TITLE, MAP_NAME, createGameDetails(PLAYER), REQUEST_ID);
            GameHandler otherHandler = gameHandlerFactory.getLastCreated();

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, PLAYER.id(), gameId);

            verify(gameHandler, never()).updatePlayerSession(anyInt(), anyLong());
            verify(otherHandler, never()).updatePlayerSession(anyInt(), anyLong());
            assertEquals(Map.of(HOST.id(), playing(gameHandler), PLAYER.id(), playing(otherHandler)),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionToRemovedGame() {
            gameTracker.removeGame(gameHandler);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler, never()).updatePlayerSession(anyInt(), anyLong());
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionWhileLockedNotAllowed() {
            gameTracker.removeConnectionToGame(HOST.id(), gameId);
            acquireLock(HOST, MATCHMAKER);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler, never()).updatePlayerSession(anyInt(), anyLong());
            assertEquals(Map.of(HOST.id(), locked(MATCHMAKER, instantSource.instant().plus(LOCK_DURATION))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionWithExpiredLock() {
            gameTracker.removeConnectionToGame(HOST.id(), gameId);
            acquireLock(HOST, MATCHMAKER);
            instantSource.advance(LOCK_DURATION.plusMillis(1));
            when(gameHandler.updatePlayerSession(HOST.id(), PLAYER_SESSION_ID)).thenReturn(true);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler).updatePlayerSession(HOST.id(), PLAYER_SESSION_ID);
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionWithExpiredLockPlayerNotInGame() {
            gameTracker.removeConnectionToGame(HOST.id(), gameId);
            acquireLock(HOST, MATCHMAKER);
            instantSource.advance(LOCK_DURATION.plusMillis(1));
            when(gameHandler.updatePlayerSession(HOST.id(), PLAYER_SESSION_ID)).thenReturn(false);

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler).updatePlayerSession(HOST.id(), PLAYER_SESSION_ID);
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRestoreConnectionWhileLaunchingNotAllowed() {
            gameTracker.removeConnectionToGame(HOST.id(), gameId);
            gameTracker.handleServiceLaunchRequest(Message.of(serviceGameRequest(HOST)));

            gameTracker.restoreConnectionToGame(PLAYER_SESSION_ID, HOST.id(), gameId);

            verify(gameHandler, never()).updatePlayerSession(anyInt(), anyLong());
            assertEquals(Map.of(HOST.id(), serviceLaunching()), gameTracker.getPlayerGameStateMap());
        }
    }

    @Nested
    class PlayerLocks {

        @Test
        void testAcquireLock() {
            Message<PlayerLockResponse> response = acquireLock(PLAYER, MATCHMAKER);

            assertEquals(new PlayerLockResponse("lock-request", new PlayerLockResponse.State.Accepted()),
                         response.getPayload());
            assertEquals("player.lock.accepted", routingKey(response));
            assertEquals(Map.of(PLAYER.id(), locked(MATCHMAKER, instantSource.instant().plus(LOCK_DURATION))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testAcquireLockAgainExtendsExpiry() {
            acquireLock(PLAYER, MATCHMAKER);
            instantSource.advance(Duration.ofSeconds(10));

            Message<PlayerLockResponse> response = acquireLock(PLAYER, MATCHMAKER);

            assertEquals(new PlayerLockResponse.State.Accepted(), response.getPayload().state());
            assertEquals(Map.of(PLAYER.id(), locked(MATCHMAKER, instantSource.instant().plus(LOCK_DURATION))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testAcquireLockForOtherGameTypeRejected() {
            acquireLock(PLAYER, MATCHMAKER);

            Message<PlayerLockResponse> response = acquireLock(PLAYER, TOURNAMENT);

            assertEquals(new PlayerLockResponse("lock-request", new PlayerLockResponse.State.Rejected()),
                         response.getPayload());
            assertEquals("player.lock.rejected", routingKey(response));
            assertEquals(Map.of(PLAYER.id(), locked(MATCHMAKER, instantSource.instant().plus(LOCK_DURATION))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testAcquireLockWhilePlayingRejected() {
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();

            Message<PlayerLockResponse> response = acquireLock(HOST, MATCHMAKER);

            assertEquals(new PlayerLockResponse.State.Rejected(), response.getPayload().state());
            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testAcquireLockWhileServiceLaunchingRejected() {
            gameTracker.handleServiceLaunchRequest(Message.of(serviceGameRequest(PLAYER)));

            Message<PlayerLockResponse> response = acquireLock(PLAYER, MATCHMAKER);

            assertEquals(new PlayerLockResponse.State.Rejected(), response.getPayload().state());
            assertEquals(Map.of(PLAYER.id(), serviceLaunching()),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testReleaseLock() {
            acquireLock(PLAYER, MATCHMAKER);

            Message<PlayerLockResponse> response = releaseLock(PLAYER, MATCHMAKER);

            assertEquals(new PlayerLockResponse("lock-request", new PlayerLockResponse.State.Accepted()),
                         response.getPayload());
            assertEquals("player.lock.accepted", routingKey(response));
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testReleaseLockForOtherGameTypeKeepsLock() {
            acquireLock(PLAYER, MATCHMAKER);

            Message<PlayerLockResponse> response = releaseLock(PLAYER, TOURNAMENT);

            assertEquals(new PlayerLockResponse.State.Accepted(), response.getPayload().state());
            assertEquals(Map.of(PLAYER.id(), locked(MATCHMAKER, instantSource.instant().plus(LOCK_DURATION))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testReleaseLockWithoutLock() {
            Message<PlayerLockResponse> response = releaseLock(PLAYER, MATCHMAKER);

            assertEquals(new PlayerLockResponse.State.Accepted(), response.getPayload().state());
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testReleaseLockWhilePlayingKeepsGame() {
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();

            releaseLock(HOST, MATCHMAKER);

            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLockedPlayerCannotHostGame() {
            acquireLock(HOST, MATCHMAKER);

            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);

            assertEquals(0, gameHandlerFactory.getCreatedCount());
            assertEquals(Map.of(HOST.id(), locked(MATCHMAKER, instantSource.instant().plus(LOCK_DURATION))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLockedPlayerCannotJoinGame() {
            GameDetails gameDetails = createGameDetails(HOST);
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, gameDetails, REQUEST_ID);
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();
            when(gameHandler.isJoinable()).thenReturn(true);
            when(gameHandler.passwordMatches(null)).thenReturn(true);
            when(gameHandler.isVisibleToPlayer(PLAYER)).thenReturn(true);
            when(gameHandler.getDetails()).thenReturn(gameDetails);
            acquireLock(PLAYER, MATCHMAKER);

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, gameHandler.getGameId(), null, REQUEST_ID);

            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed(
                                                                                "player_not_ready",
                                                                                gameHandler.getGameId())));
            verify(gameHandler, never()).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
            assertEquals(
                    Map.of(HOST.id(), playing(gameHandler), PLAYER.id(),
                           locked(MATCHMAKER, instantSource.instant().plus(LOCK_DURATION))),
                    gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testReleasedPlayerCanHostGame() {
            acquireLock(HOST, MATCHMAKER);
            releaseLock(HOST, MATCHMAKER);

            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);

            assertEquals(Map.of(HOST.id(), playing(gameHandlerFactory.getLastCreated())),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLockNotRemovedBeforeExpirationTime() {
            acquireLock(PLAYER, MATCHMAKER);
            instantSource.advance(LOCK_DURATION.minus(Duration.ofNanos(1)));

            gameTracker.cleanUpExpiredStates();

            assertEquals(Map.of(PLAYER.id(), locked(MATCHMAKER, instantSource.instant().plus(Duration.ofNanos(1)))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLockRemovedAtExpirationTime() {
            acquireLock(PLAYER, MATCHMAKER);
            instantSource.advance(LOCK_DURATION);

            gameTracker.cleanUpExpiredStates();

            assertEquals(Map.of(),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testExpiredLockRemoved() {
            acquireLock(PLAYER, MATCHMAKER);
            instantSource.advance(LOCK_DURATION.plusMillis(1));

            gameTracker.cleanUpExpiredStates();

            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testRemoveExpiredLocksKeepsOtherStates() {
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();
            acquireLock(PLAYER, MATCHMAKER);
            instantSource.advance(LOCK_DURATION.plusMillis(1));

            gameTracker.cleanUpExpiredStates();

            assertEquals(Map.of(HOST.id(), playing(gameHandler)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testPlayerCanHostAfterLockExpires() {
            acquireLock(HOST, MATCHMAKER);
            instantSource.advance(LOCK_DURATION.plusMillis(1));
            gameTracker.cleanUpExpiredStates();

            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);

            assertEquals(Map.of(HOST.id(), playing(gameHandlerFactory.getLastCreated())),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testSessionGoneRemovesLock() {
            acquireLock(PLAYER, MATCHMAKER);

            gameTracker.onSessionGone(PLAYER_SESSION_ID, PLAYER.id());

            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testExpiredLockOverwrittenByOtherGameTypeBeforeRemoval() {
            acquireLock(PLAYER, MATCHMAKER);
            instantSource.advance(LOCK_DURATION.plusMillis(1));

            Message<PlayerLockResponse> response = acquireLock(PLAYER, TOURNAMENT);

            assertEquals(new PlayerLockResponse.State.Accepted(), response.getPayload().state());
            assertEquals(Map.of(PLAYER.id(), locked(TOURNAMENT, instantSource.instant().plus(LOCK_DURATION))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testUnexpiredLockForOtherGameTypeAtExpirationTimeRejected() {
            acquireLock(PLAYER, MATCHMAKER);
            instantSource.advance(LOCK_DURATION);

            Message<PlayerLockResponse> response = acquireLock(PLAYER, TOURNAMENT);

            assertEquals(new PlayerLockResponse.State.Rejected(), response.getPayload().state());
        }

        @Test
        void testPlayerCanHostWithExpiredLockBeforeRemoval() {
            acquireLock(HOST, MATCHMAKER);
            instantSource.advance(LOCK_DURATION.plusMillis(1));

            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);

            assertEquals(Map.of(HOST.id(), playing(gameHandlerFactory.getLastCreated())),
                         gameTracker.getPlayerGameStateMap());
        }
    }

    @Nested
    class ServiceLaunch {

        private void assertRejected(Message<ServiceGameResponse> response) {
            assertEquals(new ServiceGameResponse(SERVICE_REQUEST_ID, new ServiceGameResponse.State.Rejected()),
                         response.getPayload());
            assertEquals("game.launch.rejected", routingKey(response));
            assertEquals(0, gameHandlerFactory.getCreatedCount());
        }

        @Test
        void testLaunchAcceptedCreatesGame() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));

            GameHandler gameHandler = gameHandlerFactory.getLastCreated();
            verify(gameHandler).initializeDetails(MAX_GAME_ID + 1, TITLE, MAP_NAME, serviceGameDetails());
            assertEquals(new ServiceGameResponse(SERVICE_REQUEST_ID,
                                                 new ServiceGameResponse.State.Accepted(MAX_GAME_ID + 1)),
                         response.getPayload());
            assertEquals("game.launch.accepted", routingKey(response));
        }

        @Test
        void testPlayersLaunchingUntilResponseAcked() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            gameTracker.handleServiceLaunchRequest(Message.of(request));

            GameHandler gameHandler = gameHandlerFactory.getLastCreated();
            verify(gameHandler, never()).launch(any());
            assertEquals(Map.of(HOST.id(), serviceLaunching(), PLAYER.id(),
                                serviceLaunching()), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testAckLaunchesPlayers() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();

            response.ack().toCompletableFuture().join();

            verify(gameHandler).launch(automaticLaunchDetails(HOST, 0, request.playerLaunchParameters().size()));
            verify(gameHandler).launch(automaticLaunchDetails(PLAYER, 1, request.playerLaunchParameters().size()));
            verify(gameHandler, never()).closeGame();
            assertEquals(Map.of(HOST.id(), playing(gameHandler), PLAYER.id(), playing(gameHandler)),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchConsumesLocksOfSameGameType() {
            acquireLock(HOST, MATCHMAKER);
            acquireLock(PLAYER, MATCHMAKER);

            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();
            response.ack().toCompletableFuture().join();

            assertEquals(new ServiceGameResponse.State.Accepted(MAX_GAME_ID + 1), response.getPayload().state());
            assertEquals(Map.of(HOST.id(), playing(gameHandler), PLAYER.id(), playing(gameHandler)),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchRejectedWhenPlayerLockedForOtherGameType() {
            acquireLock(HOST, MATCHMAKER);
            acquireLock(PLAYER, TOURNAMENT);

            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));

            assertRejected(response);
            assertEquals(Map.of(PLAYER.id(), locked(TOURNAMENT, instantSource.instant().plus(LOCK_DURATION))),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchAcceptedWhenPlayerHasExpiredLockForOtherGameType() {
            acquireLock(PLAYER, TOURNAMENT);
            instantSource.advance(LOCK_DURATION.plusMillis(1));

            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));

            assertEquals(new ServiceGameResponse.State.Accepted(MAX_GAME_ID + 1), response.getPayload().state());
            assertEquals(serviceLaunching(), gameTracker.getPlayerGameStateMap().get(PLAYER.id()));
        }

        @Test
        void testLaunchRejectedWhenPlayerInPlayerControlledGame() {
            gameTracker.hostGame(PLAYER_SESSION_ID, TITLE, MAP_NAME, createGameDetails(PLAYER), REQUEST_ID);
            GameHandler customGame = gameHandlerFactory.getLastCreated();
            acquireLock(HOST, MATCHMAKER);

            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));

            assertEquals(new ServiceGameResponse.State.Rejected(), response.getPayload().state());
            assertEquals("game.launch.rejected", routingKey(response));
            assertEquals(1, gameHandlerFactory.getCreatedCount());
            assertEquals(Map.of(PLAYER.id(), playing(customGame)), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchRejectedWhenPlayerAlreadyServiceLaunching() {
            ServiceGameRequest request = serviceGameRequest(PLAYER);
            gameTracker.handleServiceLaunchRequest(Message.of(request));
            GameHandler firstGame = gameHandlerFactory.getLastCreated();

            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(
                    new ServiceGameRequest("other-request", TITLE, MAP_NAME, MATCHMAKER, GAME_OPTIONS, GLOBAL.id(),
                                           FAF_MOD.id(), HOST.id(),
                                           List.of(new ServiceGameRequest.LaunchParameters(HOST_SESSION_ID, HOST.id(),
                                                                                           1, 2, Faction.UEF),
                                                   new ServiceGameRequest.LaunchParameters(PLAYER_SESSION_ID,
                                                                                           PLAYER.id(), 2, 3,
                                                                                           Faction.UEF)))));

            assertEquals(new ServiceGameResponse.State.Rejected(), response.getPayload().state());
            assertEquals(1, gameHandlerFactory.getCreatedCount());
            verify(firstGame, never()).closeGame();
            assertEquals(Map.of(PLAYER.id(), serviceLaunching()),
                         gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchRejectedWhenLeaderboardMissing() {
            acquireLock(HOST, MATCHMAKER);
            when(gameDetailsRepository.loadLeaderboard(GLOBAL.id())).thenReturn(null);

            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            assertRejected(gameTracker.handleServiceLaunchRequest(Message.of(request)));
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchRejectedWhenFeaturedModMissing() {
            when(gameDetailsRepository.loadFeaturedMod(FAF_MOD.id())).thenReturn(null);

            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            assertRejected(gameTracker.handleServiceLaunchRequest(Message.of(request)));
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchRejectedWhenPlayerMissing() {
            doReturn(List.of(HOST)).when(gameDetailsRepository).loadPlayers(any());

            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            assertRejected(gameTracker.handleServiceLaunchRequest(Message.of(request)));
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchRejectedWhenLoadedPlayerHasNoLaunchDetails() {
            doReturn(List.of(HOST, PLAYER)).when(gameDetailsRepository).loadPlayers(any());

            ServiceGameRequest request = serviceGameRequest(HOST);
            assertRejected(gameTracker.handleServiceLaunchRequest(Message.of(request)));
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchRejectedWhenHostNotInGame() {
            doReturn(List.of(PLAYER)).when(gameDetailsRepository).loadPlayers(any());

            ServiceGameRequest request = new ServiceGameRequest(SERVICE_REQUEST_ID, TITLE, MAP_NAME, MATCHMAKER,
                                                                GAME_OPTIONS, GLOBAL.id(),
                                                                FAF_MOD.id(), HOST.id(),
                                                                List.of(new ServiceGameRequest.LaunchParameters(
                                                                        PLAYER_SESSION_ID,
                                                                        PLAYER.id(), 1, 2,
                                                                        Faction.UEF)));
            assertRejected(gameTracker.handleServiceLaunchRequest(Message.of(request)));
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testLaunchRejectedWithDuplicatePlayers() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER, PLAYER);
            assertRejected(gameTracker.handleServiceLaunchRequest(Message.of(request)));
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testNackClosesGameAndClearsLaunchingState() {
            acquireLock(HOST, MATCHMAKER);
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();

            response.nack(new RuntimeException("not delivered")).toCompletableFuture().join();

            verify(gameHandler, never()).launch(any());
            verify(gameHandler).closeGame();
            assertEquals(Map.of(), gameTracker.getPlayerGameStateMap());
        }

        @Test
        void testAckAfterPlayerDisconnectedClosesGame() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();
            gameTracker.onSessionGone(PLAYER_SESSION_ID, PLAYER.id());

            response.ack().toCompletableFuture().join();

            verify(gameHandler, never()).launch(
                    automaticLaunchDetails(PLAYER, 1, request.playerLaunchParameters().size()));
            verify(gameHandler).closeGame();
            // players launched before the failure are removed by the game handler as it closes
            assertThat(gameTracker.getPlayerGameStateMap().values(), everyItem(equalTo(playing(gameHandler))));
            assertFalse(gameTracker.getPlayerGameStateMap().containsKey(PLAYER.id()));
        }

        @Test
        void testAckWithFailedPlayerLaunchClosesGame() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));
            GameHandler gameHandler = gameHandlerFactory.getLastCreated();
            when(gameHandler.launch(
                    automaticLaunchDetails(PLAYER, 1, request.playerLaunchParameters().size()))).thenReturn(false);

            response.ack().toCompletableFuture().join();

            verify(gameHandler).closeGame();
            // players launched before the failure are removed by the game handler as it closes
            assertThat(gameTracker.getPlayerGameStateMap().values(), everyItem(equalTo(playing(gameHandler))));
            assertFalse(gameTracker.getPlayerGameStateMap().containsKey(PLAYER.id()));
        }

        @Test
        void testLaunchingPlayerCannotHostGame() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            gameTracker.handleServiceLaunchRequest(Message.of(request));

            gameTracker.hostGame(PLAYER_SESSION_ID, TITLE, MAP_NAME, createGameDetails(PLAYER), SERVICE_REQUEST_ID);

            assertEquals(1, gameHandlerFactory.getCreatedCount());
            assertEquals(serviceLaunching(), gameTracker.getPlayerGameStateMap().get(PLAYER.id()));
        }

        @Test
        void testLaunchingPlayerCannotJoinGame() {
            GameDetails gameDetails = createGameDetails(HOST);
            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, gameDetails, REQUEST_ID);
            GameHandler customGame = gameHandlerFactory.getLastCreated();
            when(customGame.isJoinable()).thenReturn(true);
            when(customGame.passwordMatches(null)).thenReturn(true);
            when(customGame.isVisibleToPlayer(PLAYER)).thenReturn(true);
            when(customGame.getDetails()).thenReturn(gameDetails);
            ServiceGameRequest request = serviceGameRequest(PLAYER);
            gameTracker.handleServiceLaunchRequest(Message.of(request));

            gameTracker.joinGame(PLAYER_SESSION_ID, PLAYER, customGame.getGameId(), null, SERVICE_REQUEST_ID);

            verify(outboundEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                        new GameMessage.GameJoinFailed(
                                                                                "player_not_ready",
                                                                                customGame.getGameId())));
            verify(customGame, never()).launch(launchDetails(PLAYER_SESSION_ID, PLAYER));
            assertEquals(serviceLaunching(), gameTracker.getPlayerGameStateMap().get(PLAYER.id()));
        }

        @Test
        void testPlayerInServiceGameCannotHostGame() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);
            Message<ServiceGameResponse> response = gameTracker.handleServiceLaunchRequest(Message.of(request));
            GameHandler serviceGame = gameHandlerFactory.getLastCreated();
            response.ack().toCompletableFuture().join();

            gameTracker.hostGame(HOST_SESSION_ID, TITLE, MAP_NAME, createGameDetails(HOST), REQUEST_ID);

            assertEquals(1, gameHandlerFactory.getCreatedCount());
            verify(serviceGame, times(1)).launch(automaticLaunchDetails(HOST, 0, 2));
            assertEquals(playing(serviceGame), gameTracker.getPlayerGameStateMap().get(HOST.id()));
        }
    }

    @ApplicationScoped
    static class TestMeterRegistry extends SimpleMeterRegistry {}

    static class InstantSourceProducer {
        @Produces
        @Singleton
        ManualInstantSource instantSource() {
            return new ManualInstantSource();
        }
    }

    @Singleton
    static class GameHandlerFactory {

        private final List<GameHandler> created = Collections.synchronizedList(new ArrayList<>());
        private final Set<GameHandler> destroyed = ConcurrentHashMap.newKeySet();
        private boolean launchSucceeds = true;

        void failLaunches() {
            launchSucceeds = false;
        }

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
            when(gameHandler.launch(any())).thenReturn(launchSucceeds);
            created.add(gameHandler);
            return gameHandler;
        }

        void dispose(@Disposes GameHandler gameHandler) {
            destroyed.add(gameHandler);
        }
    }
}
