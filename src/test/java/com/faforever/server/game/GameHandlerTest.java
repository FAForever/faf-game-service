package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.game.dto.FAFMap;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameLaunchStats;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GamePlayerStats;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.RatingRange;
import com.faforever.server.game.dto.SlotHolder;
import com.faforever.server.game.dto.TeamResult;
import com.faforever.server.game.dto.Visibility;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.GameOption;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.client.dto.LobbyMode;
import com.faforever.server.message.client.dto.ResultDetails;
import com.faforever.server.message.service.GameLaunchResult;
import com.faforever.server.message.service.GameResultsCreate;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.GameInfoWithFilter;
import com.faforever.server.player.PlayerRegistry;
import com.faforever.server.player.dto.LeaderboardRating;
import com.faforever.server.testutil.CallerThreadExecutorService;
import com.faforever.server.testutil.ManualScheduledExecutorService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@NullMarked
@QuarkusComponentTest
class GameHandlerTest {

    private static final int GAME_ID = 101;
    private static final long HOST_SESSION_ID = 10;
    private static final long PLAYER_SESSION_ID = 20;
    private static final long OTHER_SESSION_ID = 30;
    private static final long NEW_SESSION_ID = 40;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final GamePlayer PLAYER = new GamePlayer(2, "player");
    private static final GamePlayer OTHER = new GamePlayer(3, "other");
    private static final String TITLE = "title";
    private static final String MAP_NAME = "scmp_007";
    private static final String MAP_FOLDER_NAME = "scmp_007.v0001";
    private static final String PASSWORD = "password";
    private static final int NUM_SLOTS = 8;
    private static final int TEAM_1 = 2;
    private static final int TEAM_2 = 3;
    private static final int HOST_ARMY = 1;
    private static final int PLAYER_ARMY = 2;
    private static final Leaderboard GLOBAL = new Leaderboard(1, "global");
    private static final FeaturedMod FAF_MOD = new FeaturedMod(1, "faf");
    private static final GameType.ServiceControlled MATCHMAKER = new GameType.ServiceControlled("matchmaker");
    private static final RatingRange NO_RATING_RANGE = new RatingRange(false, null, null);
    private static final Duration PLAYER_TIMEOUT = Duration.ofMinutes(2);

    private static final SlotHolder.Player HOST_HOLDER = new SlotHolder.Player(HOST.id());
    private static final SlotHolder.Player PLAYER_HOLDER = new SlotHolder.Player(PLAYER.id());

    private static final ResultDetails.Outcome VICTORY = ResultDetails.Outcome.Known.VICTORY;
    private static final ResultDetails.Outcome DEFEAT = ResultDetails.Outcome.Known.DEFEAT;

    @Inject
    @SuppressWarnings("CdiInjectionPointsInspection ")
    GameHandler gameHandler;
    @Inject
    ManualScheduledExecutorService scheduledExecutorService;

    @InjectMock
    PlayerGameStateRegistry playerGameStates;
    @InjectMock
    GameRegistry gameRegistry;
    @InjectMock
    PlayerRegistry playerRegistry;
    @InjectMock
    GameSettingsHandler gameSettingsHandler;
    @InjectMock
    GameHandlerRepository gameHandlerRepository;
    @InjectMock
    Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter;
    @InjectMock
    Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter;
    @InjectMock
    Emitter<GameResultsCreate> gameResultsCreateEmitter;
    @InjectMock
    Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter;
    @InjectMock
    Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter;

    @BeforeEach
    void setUp() {
        when(lobbyEmitter.send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>any())).thenReturn(
                CompletableFuture.completedFuture(null));
        when(gameSettingsHandler.getGameTitle()).thenReturn(TITLE);
        when(gameSettingsHandler.getMapFolderName()).thenReturn(MAP_FOLDER_NAME);
        when(gameSettingsHandler.getNumSlots()).thenReturn(NUM_SLOTS);
        when(gameSettingsHandler.getSimMods()).thenReturn(Map.of());
        when(gameSettingsHandler.getTeamPlayerMap()).thenReturn(Map.of());
        when(gameSettingsHandler.createGameStats()).thenReturn(launchStats(GameValidity.VALID));
    }

    private static GameDetails gameDetails() {
        return gameDetails(new Visibility.Public(Set.of()), null);
    }

    private static GameDetails gameDetails(Visibility visibility, @Nullable String password) {
        return new GameDetails(visibility, password, GLOBAL, GameType.PlayerControlled.CUSTOM, FAF_MOD, HOST,
                               NO_RATING_RANGE);
    }

    /**
     * Creates the launch stats of a 1v1 between {@link #HOST} and {@link #PLAYER}, where each player's army is
     * {@link #HOST_ARMY} and {@link #PLAYER_ARMY} respectively.
     */
    private static GameLaunchStats launchStats(GameValidity validity) {
        return new GameLaunchStats(TITLE, new FAFMap.Vault(1, true), validity, GameVictory.DEMORALIZATION,
                                   Set.of(new GamePlayerStats(HOST_HOLDER, 1, HOST_ARMY, TEAM_1, HOST_ARMY, 1),
                                          new GamePlayerStats(PLAYER_HOLDER, 1, PLAYER_ARMY, TEAM_2, PLAYER_ARMY, 2)));
    }

    private static long sessionId(GamePlayer player) {
        if (player.equals(HOST)) {
            return HOST_SESSION_ID;
        } else if (player.equals(PLAYER)) {
            return PLAYER_SESSION_ID;
        }
        return OTHER_SESSION_ID;
    }

    private static OutboundGPGMessage<GPGMessage.Server> gpgTo(long sessionId, GPGMessage.Server message) {
        return OutboundGPGMessage.forSession(sessionId, message);
    }

    private static GPGMessage.GameState gameState(GPGMessage.GameState.Value.Known value) {
        return new GPGMessage.GameState(value);
    }

    private static GPGMessage.GameResult result(int army, ResultDetails.Outcome outcome, int score) {
        return new GPGMessage.GameResult(army, new ResultDetails(outcome, score, List.of()));
    }

    private void initialize() {
        initialize(gameDetails());
    }

    private void initialize(GameDetails gameDetails) {
        gameHandler.initializeDetails(GAME_ID, TITLE, MAP_NAME, gameDetails);
    }

    private boolean launch(GamePlayer player) {
        return gameHandler.launch(new PlayerLaunchDetails.Manual(sessionId(player), player));
    }

    /**
     * Sends a gpg message from the player's current session. The gpg message executor runs on the calling thread, so
     * the message has been processed by the time this returns.
     */
    private void send(GamePlayer player, GPGMessage.Client content) {
        gameHandler.accept(new InboundGPGMessage<>(sessionId(player), player.id(), new GPGMessage.Wrapped<>(content)));
    }

    /**
     * Launches the host and has them reach the lobby, which hosts the game.
     */
    private void hostLobby() {
        initialize();
        launch(HOST);
        send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));
    }

    /**
     * Launches the player into an already hosted lobby and has them reach the lobby, which joins them to the game.
     */
    private void joinLobby(GamePlayer player) {
        launch(player);
        send(player, gameState(GPGMessage.GameState.Value.Known.LOBBY));
    }

    private void startLiveGame() {
        hostLobby();
        joinLobby(PLAYER);
        send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));
    }

    private GameInfoWithFilter lastStagedUpdate() {
        ArgumentCaptor<GameInfoWithFilter> captor = ArgumentCaptor.forClass(GameInfoWithFilter.class);
        verify(playerRegistry, atLeastOnce()).stageUpdate(captor.capture());
        return captor.getValue();
    }

    @Nested
    class Initialization {

        @Test
        void testGetGameIdBeforeInitializeThrows() {
            assertThrows(IllegalStateException.class, () -> gameHandler.getGameId());
        }

        @Test
        void testGetDetailsBeforeInitializeThrows() {
            assertThrows(IllegalStateException.class, () -> gameHandler.getDetails());
        }

        @Test
        void testCreateGameInfoBeforeInitializeIsNull() {
            assertThat(gameHandler.createGameInfo(), is(nullValue()));
        }

        @Test
        void testInitializeDetails() {
            initialize();

            assertEquals(GAME_ID, gameHandler.getGameId());
            assertEquals(gameDetails(), gameHandler.getDetails());
            assertEquals(GameHandler.State.INITIALIZING, gameHandler.getState());
            verify(gameSettingsHandler).setTitle(TITLE);
            verify(gameSettingsHandler).setMapName(MAP_NAME);
        }

        @Test
        void testInitializeDetailsTwiceThrows() {
            initialize();

            assertThrows(IllegalStateException.class, GameHandlerTest.this::initialize);
        }

        @Test
        void testInitializedGameInfoIsClosedAndHidden() {
            initialize();

            GameInfoWithFilter gameInfo = gameHandler.createGameInfo();

            assertNotNull(gameInfo);
            assertEquals(GameStatus.CLOSED, gameInfo.gameInfo().state());
            assertFalse(gameHandler.isVisibleToPlayer(PLAYER));
        }

        @Test
        void testNotJoinableBeforeHosted() {
            initialize();

            assertFalse(gameHandler.isJoinable());
        }

        @Test
        void testHostNotReachingLobbyClosesGame() {
            initialize();
            launch(HOST);

            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            verify(playerGameStates).removePlaying(HOST.id(), GAME_ID);
            verify(gameLaunchFailEmitter).send(new GameLaunchResult.Failure(GAME_ID));
            verify(gameRegistry).remove(gameHandler);
            assertEquals(GameHandler.State.ENDED, gameHandler.getState());
        }

        @Test
        void testCloseGameWithoutIdEndsGameWithoutLaunchResult() {
            gameHandler.closeGame();

            assertEquals(GameHandler.State.ENDED, gameHandler.getState());
            verify(gameRegistry).remove(gameHandler);
            verifyNoInteractions(gameLaunchFailEmitter, gameResultsCreateEmitter, gameHandlerRepository,
                                 playerRegistry);
        }

        @Test
        void testCloseGameWithoutIdDropsLaterMessages() {
            gameHandler.closeGame();

            send(HOST, new GameOption.Title("new title"));

            verifyNoInteractions(gameSettingsHandler);
        }

        @Test
        void testCloseInitializingGameFailsLaunch() {
            initialize();

            gameHandler.closeGame();

            verify(gameLaunchFailEmitter).send(new GameLaunchResult.Failure(GAME_ID));
            verify(gameRegistry).remove(gameHandler);
            assertEquals(GameHandler.State.ENDED, gameHandler.getState());
        }
    }

    @Nested
    class PasswordMatching {

        @Test
        void testNoDetailsNeverMatches() {
            assertFalse(gameHandler.passwordMatches(null));
        }

        @Test
        void testNoPasswordMatchesAnything() {
            initialize();

            assertTrue(gameHandler.passwordMatches(null));
            assertTrue(gameHandler.passwordMatches(PASSWORD));
        }

        @Test
        void testPasswordMatchesOnlySamePassword() {
            initialize(gameDetails(new Visibility.Public(Set.of()), PASSWORD));

            assertTrue(gameHandler.passwordMatches(PASSWORD));
            assertFalse(gameHandler.passwordMatches("wrong"));
            assertFalse(gameHandler.passwordMatches(null));
        }
    }

    @Nested
    class Launch {

        @Test
        void testLaunchBeforeInitializeFails() {
            assertFalse(launch(HOST));

            verifyNoInteractions(lobbyEmitter);
        }

        @Test
        void testLaunchPlayerControlledGame() {
            initialize();

            assertTrue(launch(HOST));

            verify(lobbyEmitter).send(OutboundGameMessage.forSession(HOST_SESSION_ID,
                                                                     new GameMessage.GameLaunchResponse(GAME_ID, TITLE,
                                                                                                        FAF_MOD.technicalName(),
                                                                                                        LobbyMode.DEFAULT_LOBBY,
                                                                                                        GameType.PlayerControlled.CUSTOM,
                                                                                                        GLOBAL.technicalName(),
                                                                                                        MAP_FOLDER_NAME,
                                                                                                        null, null,
                                                                                                        Map.of(), null,
                                                                                                        null)));
        }

        @Test
        void testLaunchServiceControlledGame() {
            initialize(new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL, MATCHMAKER, FAF_MOD, HOST,
                                       NO_RATING_RANGE));
            Map<String, String> gameOptions = Map.of("Share", "ShareUntilDeath");

            assertTrue(gameHandler.launch(
                    new PlayerLaunchDetails.Automatic(HOST_SESSION_ID, HOST, gameOptions, 1, 2, TEAM_1, Faction.UEF)));

            verify(lobbyEmitter).send(OutboundGameMessage.forSession(HOST_SESSION_ID,
                                                                     new GameMessage.GameLaunchResponse(GAME_ID, TITLE,
                                                                                                        FAF_MOD.technicalName(),
                                                                                                        LobbyMode.AUTO_LOBBY,
                                                                                                        MATCHMAKER,
                                                                                                        GLOBAL.technicalName(),
                                                                                                        MAP_FOLDER_NAME,
                                                                                                        1, 2,
                                                                                                        gameOptions,
                                                                                                        TEAM_1,
                                                                                                        Faction.UEF)));
        }

        @Test
        void testLaunchSamePlayerTwiceFails() {
            initialize();
            launch(HOST);

            assertFalse(launch(HOST));
        }

        @Test
        void testLaunchSendFailureRemovesPlayer() {
            initialize();
            when(lobbyEmitter.send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>any())).thenReturn(
                    CompletableFuture.failedFuture(new RuntimeException("not delivered")));

            assertFalse(launch(HOST));

            verify(playerGameStates).removePlaying(HOST.id(), GAME_ID);
        }

        @Test
        void testPlayerCanLaunchAgainAfterSendFailure() {
            initialize();
            when(lobbyEmitter.send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>any())).thenReturn(
                    CompletableFuture.failedFuture(new RuntimeException("not delivered")));
            launch(HOST);

            when(lobbyEmitter.send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>any())).thenReturn(
                    CompletableFuture.completedFuture(null));
            assertTrue(launch(HOST));
        }
    }

    @Nested
    class Lobby {

        @Test
        void testHostReachingLobbyHostsGame() {
            initialize();
            launch(HOST);
            scheduledExecutorService.advance(Duration.ofSeconds(5));
            Instant hostedAt = scheduledExecutorService.instant();

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(gpgEmitter).send(gpgTo(HOST_SESSION_ID, new GPGMessage.HostGame(MAP_FOLDER_NAME)));
            assertEquals(GameHandler.State.LOBBY, gameHandler.getState());
            assertTrue(gameHandler.isJoinable());
            GameInfo gameInfo = lastStagedUpdate().gameInfo();
            assertEquals(GameStatus.OPEN, gameInfo.state());
            assertEquals(hostedAt, gameInfo.hostedAt());
        }

        @Test
        void testServiceControlledGameNotJoinable() {
            initialize(new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL, MATCHMAKER, FAF_MOD, HOST,
                                       NO_RATING_RANGE));
            launch(HOST);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            assertEquals(GameHandler.State.LOBBY, gameHandler.getState());
            assertFalse(gameHandler.isJoinable());
        }

        @Test
        void testCreateGameInfoOnlyCountsConnectedPlayers() {
            when(gameSettingsHandler.getTeamPlayerMap()).thenReturn(Map.of(TEAM_1, Set.of(HOST.id(), PLAYER.id())));
            hostLobby();
            launch(PLAYER);

            GameInfoWithFilter gameInfo = gameHandler.createGameInfo();

            assertNotNull(gameInfo);
            assertEquals(new GameInfo(GAME_ID, TITLE, HOST.name(), GameType.PlayerControlled.CUSTOM, NUM_SLOTS, 1,
                                      GameVisibility.PUBLIC, false, GameStatus.OPEN, FAF_MOD.technicalName(),
                                      GLOBAL.technicalName(), Map.of(), MAP_FOLDER_NAME, Instant.EPOCH, null, null,
                                      null, false, Map.of(TEAM_1, Set.of(HOST.name())),
                                      Set.of(new GameInfo.Team(TEAM_1, Set.of(HOST.id())))), gameInfo.gameInfo());
        }

        @Test
        void testCreateGameInfoForPrivatePasswordedGame() {
            initialize(gameDetails(new Visibility.Private(Set.of()), PASSWORD));

            GameInfoWithFilter gameInfo = gameHandler.createGameInfo();

            assertNotNull(gameInfo);
            assertEquals(GameVisibility.PRIVATE, gameInfo.gameInfo().visibility());
            assertTrue(gameInfo.gameInfo().passwordProtected());
        }

        @Test
        void testPlayerJoinsHostedGame() {
            hostLobby();

            joinLobby(PLAYER);

            verify(gpgEmitter).send(gpgTo(PLAYER_SESSION_ID, new GPGMessage.JoinGame(HOST.name(), HOST.id())));
            verify(gpgEmitter).send(
                    gpgTo(HOST_SESSION_ID, new GPGMessage.ConnectToPeer(PLAYER.name(), PLAYER.id(), true)));
        }

        @Test
        void testPlayerJoinWaitsForHostToHost() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(gpgEmitter, never()).send(gpgTo(PLAYER_SESSION_ID, new GPGMessage.JoinGame(HOST.name(), HOST.id())));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(gpgEmitter).send(gpgTo(PLAYER_SESSION_ID, new GPGMessage.JoinGame(HOST.name(), HOST.id())));
        }

        @Test
        void testJoiningPlayerConnectsToConnectedPeers() {
            hostLobby();
            joinLobby(PLAYER);

            joinLobby(OTHER);

            verify(gpgEmitter).send(gpgTo(OTHER_SESSION_ID, new GPGMessage.JoinGame(HOST.name(), HOST.id())));
            verify(gpgEmitter).send(
                    gpgTo(HOST_SESSION_ID, new GPGMessage.ConnectToPeer(OTHER.name(), OTHER.id(), true)));
            verify(gpgEmitter).send(
                    gpgTo(OTHER_SESSION_ID, new GPGMessage.ConnectToPeer(PLAYER.name(), PLAYER.id(), true)));
            verify(gpgEmitter).send(
                    gpgTo(PLAYER_SESSION_ID, new GPGMessage.ConnectToPeer(OTHER.name(), OTHER.id(), false)));
            verify(gpgEmitter, never()).send(
                    gpgTo(PLAYER_SESSION_ID, new GPGMessage.ConnectToPeer(PLAYER.name(), PLAYER.id(), false)));
            verify(gpgEmitter, never()).send(
                    gpgTo(PLAYER_SESSION_ID, new GPGMessage.ConnectToPeer(PLAYER.name(), PLAYER.id(), true)));
            verify(gpgEmitter, never()).send(
                    gpgTo(OTHER_SESSION_ID, new GPGMessage.ConnectToPeer(OTHER.name(), OTHER.id(), false)));
            verify(gpgEmitter, never()).send(
                    gpgTo(OTHER_SESSION_ID, new GPGMessage.ConnectToPeer(OTHER.name(), OTHER.id(), true)));
        }

        @Test
        void testJoiningPlayerSkipsPeersStillConnecting() {
            hostLobby();
            launch(PLAYER);

            joinLobby(OTHER);

            verify(gpgEmitter, never()).send(
                    gpgTo(OTHER_SESSION_ID, new GPGMessage.ConnectToPeer(PLAYER.name(), PLAYER.id(), true)));
            verify(gpgEmitter, never()).send(
                    gpgTo(PLAYER_SESSION_ID, new GPGMessage.ConnectToPeer(OTHER.name(), OTHER.id(), false)));
        }

        @Test
        void testPlayerJoinFailsWhenHostLeft() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(lobbyEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                     new GameMessage.GameJoinFailed(null,
                                                                                                    "host_left_game",
                                                                                                    GAME_ID)));
        }

        @Test
        void testHostGameSettingIsApplied() {
            hostLobby();
            GameOption.Title setting = new GameOption.Title("new title");

            send(HOST, setting);

            verify(gameSettingsHandler).handleGameSetup(setting);
        }

        @Test
        void testNonHostGameSettingIsIgnored() {
            hostLobby();
            joinLobby(PLAYER);

            send(PLAYER, new GameOption.Title("new title"));

            verify(gameSettingsHandler, never()).handleGameSetup(any());
        }

        @Test
        void testGameSettingBeforeLobbyIsIgnored() {
            initialize();
            launch(HOST);

            send(HOST, new GameOption.Title("new title"));

            verify(gameSettingsHandler, never()).handleGameSetup(any());
        }

        @Test
        void testIceMessageForwardedToReceiver() {
            hostLobby();
            joinLobby(PLAYER);

            send(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate"));

            verify(gpgEmitter).send(gpgTo(PLAYER_SESSION_ID, new GPGMessage.IceMsg(HOST.id(), "candidate")));
        }

        @Test
        @SuppressWarnings("unchecked")
        void testIceMessageForUnknownReceiverIgnored() {
            hostLobby();
            clearInvocations(gpgEmitter);

            send(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate"));

            verifyNoInteractions(gpgEmitter);
        }

        @Test
        void testIceMessageUsesUpdatedSession() {
            hostLobby();
            joinLobby(PLAYER);

            assertTrue(gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            send(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate"));

            verify(gpgEmitter).send(gpgTo(NEW_SESSION_ID, new GPGMessage.IceMsg(HOST.id(), "candidate")));
        }

        @Test
        void testUpdateSessionForPlayerNotInGame() {
            hostLobby();

            assertFalse(gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
        }

        @Test
        void testPlayerNotReachingLobbyIsRemoved() {
            hostLobby();
            launch(PLAYER);

            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            verify(playerGameStates).removePlaying(PLAYER.id(), GAME_ID);
            verify(gameSettingsHandler, never()).removePlayer(PLAYER.id());
            assertEquals(GameHandler.State.LOBBY, gameHandler.getState());
        }

        @Test
        void testPlayerReachingLobbyIsNotTimedOut() {
            hostLobby();
            joinLobby(PLAYER);

            scheduledExecutorService.advance(PLAYER_TIMEOUT.multipliedBy(2));

            verify(playerGameStates, never()).removePlaying(anyInt(), anyInt());
        }

        @Test
        void testDisconnectedPlayerIsRemovedAfterTimeout() {
            hostLobby();
            joinLobby(PLAYER);

            gameHandler.markPlayerDisconnected(PLAYER_SESSION_ID, PLAYER.id());
            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            verify(playerGameStates).removePlaying(PLAYER.id(), GAME_ID);
            verify(gameSettingsHandler).removePlayer(PLAYER.id());
        }

        @Test
        void testReconnectedPlayerIsNotRemoved() {
            hostLobby();
            joinLobby(PLAYER);

            gameHandler.markPlayerDisconnected(PLAYER_SESSION_ID, PLAYER.id());
            assertTrue(gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            scheduledExecutorService.advance(PLAYER_TIMEOUT.multipliedBy(2));

            verify(playerGameStates, never()).removePlaying(anyInt(), anyInt());
        }

        @Test
        void testDisconnectFromOldSessionIgnored() {
            hostLobby();
            joinLobby(PLAYER);
            gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID);

            gameHandler.markPlayerDisconnected(PLAYER_SESSION_ID, PLAYER.id());
            scheduledExecutorService.advance(PLAYER_TIMEOUT.multipliedBy(2));

            verify(playerGameStates, never()).removePlaying(anyInt(), anyInt());
        }

        @Test
        void testPlayerLeavingLobbyDisconnectsPeers() {
            hostLobby();
            joinLobby(PLAYER);
            joinLobby(OTHER);

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            verify(playerGameStates).removePlaying(PLAYER.id(), GAME_ID);
            verify(gameSettingsHandler).removePlayer(PLAYER.id());
            verify(gpgEmitter).send(gpgTo(HOST_SESSION_ID, new GPGMessage.DisconnectFromPeer(PLAYER.id())));
            verify(gpgEmitter).send(gpgTo(OTHER_SESSION_ID, new GPGMessage.DisconnectFromPeer(PLAYER.id())));
            assertEquals(GameHandler.State.LOBBY, gameHandler.getState());
        }

        @Test
        void testHostLeavingLobbyClosesGame() {
            hostLobby();
            joinLobby(PLAYER);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            verify(gameLaunchFailEmitter).send(new GameLaunchResult.Failure(GAME_ID));
            verify(playerGameStates).removePlaying(HOST.id(), GAME_ID);
            verify(playerGameStates).removePlaying(PLAYER.id(), GAME_ID);
            verify(gameRegistry).remove(gameHandler);
            verify(gameLaunchCreateEmitter, never()).send(any(GameLaunchResult.Success.class));
            assertEquals(GameHandler.State.ENDED, gameHandler.getState());
            assertEquals(GameStatus.CLOSED, lastStagedUpdate().gameInfo().state());
        }

        @Test
        void testCloseGameTwiceOnlyClosesOnce() {
            hostLobby();

            gameHandler.closeGame();
            gameHandler.closeGame();

            verify(gameLaunchFailEmitter).send(new GameLaunchResult.Failure(GAME_ID));
            verify(gameRegistry).remove(gameHandler);
        }

        @Test
        void testMessagesAfterCloseAreDropped() {
            hostLobby();
            gameHandler.closeGame();
            clearInvocations(gameSettingsHandler);

            send(HOST, new GameOption.Title("new title"));

            verify(gameSettingsHandler, never()).handleGameSetup(any());
        }

        @Test
        void testFailedMessageDoesNotStopProcessing() {
            hostLobby();

            send(PLAYER, new GameOption.Title("from player not in game"));
            GameOption.Title setting = new GameOption.Title("new title");
            send(HOST, setting);

            verify(gameSettingsHandler).handleGameSetup(setting);
        }

        @Test
        void testNonHostLaunchingIgnored() {
            hostLobby();
            joinLobby(PLAYER);

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertEquals(GameHandler.State.LOBBY, gameHandler.getState());
            verifyNoInteractions(gameLaunchCreateEmitter);
        }

        @Test
        void testLaunchingBeforeLobbyIgnored() {
            initialize();
            launch(HOST);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertEquals(GameHandler.State.INITIALIZING, gameHandler.getState());
            verifyNoInteractions(gameLaunchCreateEmitter);
        }
    }

    @Nested
    class VisibilityFilter {

        private void hostLobbyWith(Visibility visibility) {
            initialize(gameDetails(visibility, null));
            launch(HOST);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));
        }

        @Test
        void testPublicGameVisibleToAll() {
            hostLobbyWith(new Visibility.Public(Set.of()));

            assertTrue(gameHandler.isVisibleToPlayer(PLAYER));
            verifyNoInteractions(gameHandlerRepository);
        }

        @Test
        void testPublicGameHiddenFromFoes() {
            hostLobbyWith(new Visibility.Public(Set.of(PLAYER.id())));
            when(gameHandlerRepository.loadPlayerRating(anyInt(), anyInt())).thenReturn(Optional.empty());

            assertFalse(gameHandler.isVisibleToPlayer(PLAYER));
            assertTrue(gameHandler.isVisibleToPlayer(OTHER));
        }

        @Test
        void testPrivateGameVisibleOnlyToFriends() {
            hostLobbyWith(new Visibility.Private(Set.of(PLAYER.id())));
            when(gameHandlerRepository.loadPlayerRating(anyInt(), anyInt())).thenReturn(Optional.empty());

            assertTrue(gameHandler.isVisibleToPlayer(PLAYER));
            assertFalse(gameHandler.isVisibleToPlayer(OTHER));
        }

        @Test
        void testGameAlwaysVisibleToPlayersInIt() {
            hostLobbyWith(new Visibility.Private(Set.of()));

            assertTrue(gameHandler.isVisibleToPlayer(HOST));
        }

        @Test
        void testLiveGameVisibleToAll() {
            hostLobbyWith(new Visibility.Private(Set.of()));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertTrue(gameHandler.isVisibleToPlayer(OTHER));
        }
    }

    @Nested
    class RatingRangeFilter {

        static final RatingRange ENFORCED_RANGE = new RatingRange(true, 1000, 2000);

        private void hostLobbyWith(Visibility visibility, RatingRange ratingRange) {
            initialize(new GameDetails(visibility, null, GLOBAL, GameType.PlayerControlled.CUSTOM, FAF_MOD, HOST,
                                       ratingRange));
            launch(HOST);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));
        }

        /**
         * Gives the player a rating with no deviation, so their displayed rating is exactly {@code rating}.
         */
        private void givenRating(GamePlayer player, double rating) {
            when(gameHandlerRepository.loadPlayerRating(player.id(), GLOBAL.id())).thenReturn(
                    Optional.of(new LeaderboardRating(GLOBAL.id(), rating, 0)));
        }

        @Test
        void testEnforcedRangeShowsPlayerInRange() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);
            givenRating(PLAYER, 1500);

            assertTrue(gameHandler.isVisibleToPlayer(PLAYER));
            verify(gameHandlerRepository).loadPlayerRating(PLAYER.id(), GLOBAL.id());
        }

        @Test
        void testEnforcedRangeHidesPlayerBelowMin() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);
            givenRating(PLAYER, 999);

            assertFalse(gameHandler.isVisibleToPlayer(PLAYER));
        }

        @Test
        void testEnforcedRangeHidesPlayerAboveMax() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);
            givenRating(PLAYER, 2001);

            assertFalse(gameHandler.isVisibleToPlayer(PLAYER));
        }

        @Test
        void testEnforcedRangeUsesDisplayedRating() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);
            when(gameHandlerRepository.loadPlayerRating(PLAYER.id(), GLOBAL.id())).thenReturn(
                    Optional.of(new LeaderboardRating(GLOBAL.id(), 1500, 200)));

            assertFalse(gameHandler.isVisibleToPlayer(PLAYER));
        }

        @Test
        void testEnforcedRangeTreatsMissingRatingAsZero() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);
            when(gameHandlerRepository.loadPlayerRating(PLAYER.id(), GLOBAL.id())).thenReturn(Optional.empty());

            assertFalse(gameHandler.isVisibleToPlayer(PLAYER));
        }

        @Test
        void testEnforcedRangeStillHidesFoes() {
            hostLobbyWith(new Visibility.Public(Set.of(PLAYER.id())), ENFORCED_RANGE);
            givenRating(PLAYER, 1500);

            assertFalse(gameHandler.isVisibleToPlayer(PLAYER));
        }

        @Test
        void testEnforcedRangeStillHidesNonFriends() {
            hostLobbyWith(new Visibility.Private(Set.of()), ENFORCED_RANGE);
            givenRating(PLAYER, 1500);

            assertFalse(gameHandler.isVisibleToPlayer(PLAYER));
        }

        @Test
        void testEnforcedRangeAlwaysShowsPlayersInGame() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);
            givenRating(HOST, 0);

            assertTrue(gameHandler.isVisibleToPlayer(HOST));
        }

        @Test
        void testEnforcedRangeWithoutBoundsVisibleToAll() {
            hostLobbyWith(new Visibility.Public(Set.of()), new RatingRange(true, null, null));

            assertTrue(gameHandler.isVisibleToPlayer(PLAYER));
            verifyNoInteractions(gameHandlerRepository);
        }

        @Test
        void testUnenforcedRangeVisibleToAll() {
            hostLobbyWith(new Visibility.Public(Set.of()), new RatingRange(false, 1000, 2000));

            assertTrue(gameHandler.isVisibleToPlayer(PLAYER));
            verifyNoInteractions(gameHandlerRepository);
        }

        @Test
        void testUnenforcedRangeIgnoredWhenFilteringFoes() {
            hostLobbyWith(new Visibility.Public(Set.of(OTHER.id())), new RatingRange(false, 1000, 2000));
            givenRating(PLAYER, 0);

            assertTrue(gameHandler.isVisibleToPlayer(PLAYER));
        }

        @Test
        void testLiveGameIgnoresEnforcedRange() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);
            givenRating(PLAYER, 0);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertTrue(gameHandler.isVisibleToPlayer(PLAYER));
        }
    }

    @Nested
    class LiveGame {

        @Test
        void testHostLaunchingStartsGame() {
            hostLobby();
            joinLobby(PLAYER);
            scheduledExecutorService.advance(Duration.ofSeconds(30));
            Instant launchedAt = scheduledExecutorService.instant();

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertEquals(GameHandler.State.LIVE, gameHandler.getState());
            assertFalse(gameHandler.isJoinable());
            verify(gameHandlerRepository).saveLaunchStats(GAME_ID, launchedAt, launchStats(GameValidity.VALID),
                                                          gameDetails());
            verify(gameLaunchCreateEmitter).send(new GameLaunchResult.Success(GAME_ID));
            GameInfo gameInfo = lastStagedUpdate().gameInfo();
            assertEquals(GameStatus.PLAYING, gameInfo.state());
            assertEquals(launchedAt.getEpochSecond(), gameInfo.launchedAt());
        }

        @Test
        void testLaunchingTwiceOnlyLaunchesOnce() {
            startLiveGame();

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            verify(gameLaunchCreateEmitter).send(new GameLaunchResult.Success(GAME_ID));
        }

        @Test
        void testGameSettingIgnoredWhenLive() {
            startLiveGame();

            send(HOST, new GameOption.Title("new title"));

            verify(gameSettingsHandler, never()).handleGameSetup(any());
        }

        @Test
        void testPlayerLeavingLiveGameKeepsSettings() {
            startLiveGame();

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            verify(playerGameStates).removePlaying(PLAYER.id(), GAME_ID);
            verify(gameSettingsHandler, never()).removePlayer(anyInt());
            assertEquals(GameHandler.State.LIVE, gameHandler.getState());
        }

        @Test
        void testGameContinuesUntilAllPlayersEnded() {
            startLiveGame();

            send(HOST, new GPGMessage.GameEnded());

            assertEquals(GameHandler.State.LIVE, gameHandler.getState());
            verify(gameRegistry, never()).remove(any());
        }

        @Test
        void testAllPlayersEndedFinishesGame() {
            startLiveGame();
            scheduledExecutorService.advance(Duration.ofMinutes(20));
            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(HOST, result(PLAYER_ARMY, DEFEAT, -10));
            send(PLAYER, result(HOST_ARMY, VICTORY, 10));
            send(PLAYER, result(PLAYER_ARMY, DEFEAT, -10));
            Instant endedAt = scheduledExecutorService.instant();

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            verify(gameHandlerRepository).saveFinishStats(GAME_ID, endedAt, GameValidity.VALID, Set.of(new TeamResult(
                    Map.of(HOST_HOLDER, new TeamResult.ArmyResult(TeamResult.Outcome.VICTORY, 10))), new TeamResult(
                    Map.of(PLAYER_HOLDER, new TeamResult.ArmyResult(TeamResult.Outcome.DEFEAT, -10)))));
            verify(gameResultsCreateEmitter).send(new GameResultsCreate(GAME_ID, GLOBAL.technicalName()));
            verify(playerGameStates).removePlaying(HOST.id(), GAME_ID);
            verify(playerGameStates).removePlaying(PLAYER.id(), GAME_ID);
            verify(gameRegistry).remove(gameHandler);
            verifyNoInteractions(gameLaunchFailEmitter);
            assertEquals(GameHandler.State.ENDED, gameHandler.getState());
            assertEquals(GameStatus.CLOSED, lastStagedUpdate().gameInfo().state());
        }

        @Test
        void testCloseLiveGameFinishesGame() {
            startLiveGame();

            gameHandler.closeGame();

            verify(gameHandlerRepository).saveFinishStats(eq(GAME_ID), any(), eq(GameValidity.UNKNOWN_RESULT), any());
            verify(gameResultsCreateEmitter).send(new GameResultsCreate(GAME_ID, GLOBAL.technicalName()));
            verifyNoInteractions(gameLaunchFailEmitter);
        }

        @Test
        void testEndedPlayerDisconnectingIsRemoved() {
            startLiveGame();
            send(PLAYER, new GPGMessage.GameEnded());

            gameHandler.markPlayerDisconnected(PLAYER_SESSION_ID, PLAYER.id());

            verify(playerGameStates).removePlaying(PLAYER.id(), GAME_ID);
            assertEquals(GameHandler.State.LIVE, gameHandler.getState());
        }

        @Test
        void testGameClosesWhenRemainingPlayerTimesOutAfterOthersEnded() {
            startLiveGame();
            gameHandler.markPlayerDisconnected(PLAYER_SESSION_ID, PLAYER.id());
            send(HOST, new GPGMessage.GameEnded());

            verify(gameRegistry, never()).remove(any());

            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            verify(gameRegistry).remove(gameHandler);
            assertEquals(GameHandler.State.ENDED, gameHandler.getState());
        }

        @Test
        void testReconnectingPlayerKeepsGameOpenAfterOthersEnded() {
            startLiveGame();
            gameHandler.markPlayerDisconnected(PLAYER_SESSION_ID, PLAYER.id());
            send(HOST, new GPGMessage.GameEnded());

            assertTrue(gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            scheduledExecutorService.advance(Duration.ofMinutes(10));

            verify(gameRegistry, never()).remove(any());
            assertEquals(GameHandler.State.LIVE, gameHandler.getState());
        }

        @Test
        void testLaunchValidityIsUsedWhenResultsAgree() {
            when(gameSettingsHandler.createGameStats()).thenReturn(launchStats(GameValidity.HAS_AI_PLAYERS));
            startLiveGame();
            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(HOST, result(PLAYER_ARMY, DEFEAT, -10));

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            verify(gameHandlerRepository).saveFinishStats(eq(GAME_ID), any(), eq(GameValidity.HAS_AI_PLAYERS), any());
        }

        @Test
        void testTooManyDesyncs() {
            startLiveGame();
            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(HOST, result(PLAYER_ARMY, DEFEAT, -10));
            for (int i = 0; i < 21; i++) {
                send(HOST, new GPGMessage.Desync(i, HOST_ARMY, "a", "b"));
            }

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            verify(gameHandlerRepository).saveFinishStats(eq(GAME_ID), any(), eq(GameValidity.TOO_MANY_DESYNCS), any());
        }

        @Test
        void testDesyncsAtLimitAreAllowed() {
            startLiveGame();
            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(HOST, result(PLAYER_ARMY, DEFEAT, -10));
            for (int i = 0; i < 20; i++) {
                send(HOST, new GPGMessage.Desync(i, HOST_ARMY, "a", "b"));
            }

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            verify(gameHandlerRepository).saveFinishStats(eq(GAME_ID), any(), eq(GameValidity.VALID), any());
        }
    }

    @Singleton
    static class TestMeterRegistry extends SimpleMeterRegistry {}

    static class ExecutorProducer {
        @Produces
        @Singleton
        ManualScheduledExecutorService executor() {
            return new ManualScheduledExecutorService();
        }

        @Produces
        @Dependent
        @GpgMessageExecutor
        ExecutorService gpgMessageExecutor() {
            return new CallerThreadExecutorService();
        }
    }
}
