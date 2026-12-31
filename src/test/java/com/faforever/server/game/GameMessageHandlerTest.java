package com.faforever.server.game;

import com.faforever.server.domain.FriendOrFoeEntity;
import com.faforever.server.domain.GameJoinLogEntity;
import com.faforever.server.game.PlayerGameState.StartId;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.event.GamePlayerEvent;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameAccess;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.service.InboundGameMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.dto.LeaderboardRating;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
class GameMessageHandlerTest {

    private static final int GAME_ID = 101;
    private static final long HOST_SESSION_ID = 10;
    private static final long PLAYER_SESSION_ID = 20;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final GamePlayer PLAYER = new GamePlayer(2, "player");
    private static final String TITLE = "title";
    private static final String MAP_NAME = "scmp_009";
    private static final Leaderboard GLOBAL = new Leaderboard(1, "global");
    private static final FeaturedMod FAF_MOD = new FeaturedMod(1, "faf");
    private static final FeaturedMod COOP_MOD = new FeaturedMod(2, "coop");
    private static final String PASSWORD = "password";
    private static final String REQUEST_ID = "request";
    private static final StartId HOST_LAUNCH_ID = new StartId.Host(REQUEST_ID);
    private static final PlayerLaunchDetails HOST_LAUNCH_DETAILS = new PlayerLaunchDetails.Manual(HOST_SESSION_ID,
                                                                                                  HOST);
    private static final PlayerLaunchDetails PLAYER_LAUNCH_DETAILS = new PlayerLaunchDetails.Manual(PLAYER_SESSION_ID,
                                                                                                    PLAYER);

    @Inject
    GameMessageHandler gameMessageHandler;
    @InjectMock
    GameMetrics gameMetrics;
    @InjectMock
    PlayerGameStateRegistry playerGameStates;
    @InjectMock
    GameRegistry gameRegistry;
    @InjectMock
    GameMessageHandlerRepository gameMessageHandlerRepository;
    @InjectMock
    GameObjectRepository gameObjectRepository;
    @InjectMock
    Emitter<OutboundGameMessage<GameMessage.Server>> outboundEmitter;

    private final GameHandler gameHandler = Mockito.mock(GameHandler.class);

    @BeforeEach
    void setUp() {
        when(gameMessageHandlerRepository.loadFeaturedMod(FAF_MOD.technicalName())).thenReturn(FAF_MOD);
        when(gameObjectRepository.loadLeaderboard(GLOBAL.id())).thenReturn(GLOBAL);
        when(gameObjectRepository.loadPlayer(HOST.id())).thenReturn(HOST);
        when(gameObjectRepository.loadPlayer(PLAYER.id())).thenReturn(PLAYER);
        when(gameHandler.getGameId()).thenReturn(GAME_ID);
    }

    private static GameDetails gameDetails(Visibility visibility, @Nullable String password, RatingRange ratingRange) {
        return new GameDetails(visibility, password, GLOBAL, GameType.PlayerControlled.CUSTOM, FAF_MOD, HOST,
                               ratingRange);
    }

    private static GameDetails gameDetails(Visibility visibility) {
        return gameDetails(visibility, null, new RatingRange(false, null, null));
    }

    private static GameMessage.HostGameRequest hostRequest(String title, @Nullable String mapName,
                                                           @Nullable String featuredMod, GameVisibility visibility) {
        return new GameMessage.HostGameRequest(REQUEST_ID, mapName, title, featuredMod, new boolean[0], 0,
                                               GameAccess.PUBLIC, null, visibility, null, null, false);
    }

    private static GameMessage.HostGameRequest hostRequest() {
        return hostRequest(TITLE, MAP_NAME, null, GameVisibility.PUBLIC);
    }

    private static GameMessage.JoinGameRequest joinRequest() {
        return new GameMessage.JoinGameRequest(REQUEST_ID, GAME_ID, PASSWORD);
    }

    private static GameMessage.RestoreGameSessionRequest restoreRequest() {
        return new GameMessage.RestoreGameSessionRequest(REQUEST_ID, GAME_ID);
    }

    private boolean host(GameMessage.HostGameRequest request) {
        return gameMessageHandler.processRequest(new InboundGameMessage<>(HOST_SESSION_ID, HOST.id(), request));
    }

    private boolean player(GameMessage.Client request) {
        return gameMessageHandler.processRequest(new InboundGameMessage<>(PLAYER_SESSION_ID, PLAYER.id(), request));
    }

    private void stubHostSucceeds() {
        when(playerGameStates.tryPrepareStart(HOST.id(), GameType.PlayerControlled.CUSTOM, HOST_LAUNCH_ID))
                .thenReturn(true);
        when(gameRegistry.create(any(), any(), any())).thenReturn(gameHandler);
        when(playerGameStates.start(gameHandler, HOST_LAUNCH_DETAILS, HOST_LAUNCH_ID)).thenReturn(true);
    }

    private void stubJoinSucceeds() {
        when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
        stubJoinCheck(GameHandler.JoinCheck.JOINABLE);
        when(playerGameStates.start(gameHandler, PLAYER_LAUNCH_DETAILS, null)).thenReturn(true);
    }

    private void stubJoinCheck(GameHandler.JoinCheck joinCheck) {
        when(gameHandler.checkJoin(eq(PLAYER.id()), eq(PASSWORD), any())).thenReturn(joinCheck);
    }

    private void stubRestoreSucceeds() {
        when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
        when(playerGameStates.tryRestore(PLAYER.id(), GAME_ID)).thenReturn(true);
        when(gameHandler.updatePlayerSession(PLAYER.id(), PLAYER_SESSION_ID)).thenReturn(
                GameHandler.RestoreResult.RESTORED);
    }

    private void verifyHostFailed(String reason) {
        verify(outboundEmitter).send(
                OutboundGameMessage.forSession(HOST_SESSION_ID, new GameMessage.GameHostFailed(REQUEST_ID, reason)));
    }

    private void verifyJoinFailed(String reason) {
        verify(outboundEmitter).send(OutboundGameMessage.forSession(
                PLAYER_SESSION_ID, new GameMessage.GameJoinFailed(REQUEST_ID, reason, GAME_ID)));
    }

    private void verifyRestoreFailed(String reason) {
        verify(outboundEmitter).send(OutboundGameMessage.forSession(
                PLAYER_SESSION_ID, new GameMessage.GameRestoreFailed(REQUEST_ID, reason, GAME_ID)));
    }

    @Nested
    class HostGame {

        @BeforeEach
        void setUp() {
            stubHostSucceeds();
        }

        private void assertRejectedBeforeLaunching(GameMessage.HostGameRequest request, String reason) {
            assertFalse(host(request));

            verifyHostFailed(reason);
            verify(playerGameStates, never()).tryPrepareStart(anyInt(), any(), any());
            verify(gameRegistry, never()).create(any(), any(), any());
        }

        @Test
        void testHostGame() {
            assertTrue(host(hostRequest()));

            verify(gameRegistry).create(TITLE, MAP_NAME, gameDetails(new Visibility.Public(Set.of())));
            verify(playerGameStates).start(gameHandler, HOST_LAUNCH_DETAILS, HOST_LAUNCH_ID);
            verify(gameHandler, never()).closeGame();
            verifyNoInteractions(outboundEmitter);
        }

        @Test
        void testDefaultsMapAndFeaturedMod() {
            assertTrue(host(hostRequest(TITLE, null, null, GameVisibility.PUBLIC)));

            verify(gameRegistry).create(TITLE, "scmp_007", gameDetails(new Visibility.Public(Set.of())));
        }

        @ParameterizedTest
        @ValueSource(strings = {"coop", "Coop", "COOP"})
        void testCoopFeaturedModHostsCoopGame(@SkipInject String technicalName) {
            when(gameMessageHandlerRepository.loadFeaturedMod(technicalName)).thenReturn(COOP_MOD);
            when(playerGameStates.tryPrepareStart(HOST.id(), GameType.PlayerControlled.COOP, HOST_LAUNCH_ID))
                    .thenReturn(true);

            assertTrue(host(hostRequest(TITLE, MAP_NAME, technicalName, GameVisibility.PUBLIC)));

            verify(gameRegistry).create(TITLE, MAP_NAME,
                                        new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL,
                                                        GameType.PlayerControlled.COOP, COOP_MOD, HOST,
                                                        new RatingRange(false, null, null)));
            verify(playerGameStates).start(gameHandler, HOST_LAUNCH_DETAILS, HOST_LAUNCH_ID);
            verifyNoInteractions(outboundEmitter);
        }

        @Test
        void testOtherFeaturedModHostsCustomGame() {
            FeaturedMod nomads = new FeaturedMod(3, "nomads");
            when(gameMessageHandlerRepository.loadFeaturedMod(nomads.technicalName())).thenReturn(nomads);

            assertTrue(host(hostRequest(TITLE, MAP_NAME, nomads.technicalName(), GameVisibility.PUBLIC)));

            verify(gameRegistry).create(TITLE, MAP_NAME,
                                        new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL,
                                                        GameType.PlayerControlled.CUSTOM, nomads, HOST,
                                                        new RatingRange(false, null, null)));
        }

        @Test
        void testCoopHostNotReadyRejected() {
            when(gameMessageHandlerRepository.loadFeaturedMod(COOP_MOD.technicalName())).thenReturn(COOP_MOD);
            when(playerGameStates.tryPrepareStart(HOST.id(), GameType.PlayerControlled.COOP, HOST_LAUNCH_ID))
                    .thenReturn(false);

            assertFalse(host(hostRequest(TITLE, MAP_NAME, COOP_MOD.technicalName(), GameVisibility.PUBLIC)));

            verifyHostFailed("player_not_ready");
            verify(gameRegistry, never()).create(any(), any(), any());
        }

        @Test
        void testPasswordAndRatingRangePassedToGame() {
            assertTrue(host(new GameMessage.HostGameRequest(REQUEST_ID, MAP_NAME, TITLE, null, new boolean[0], 0,
                                                            GameAccess.PASSWORD, PASSWORD, GameVisibility.PUBLIC,
                                                            500, 1500, true)));

            verify(gameRegistry).create(TITLE, MAP_NAME, gameDetails(new Visibility.Public(Set.of()), PASSWORD,
                                                                     new RatingRange(true, 500, 1500)));
        }

        @Test
        void testPublicGameHiddenFromFoes() {
            when(gameMessageHandlerRepository.loadFriendsAndFoes(HOST.id(), FriendOrFoeEntity.Status.FOE)).thenReturn(
                    List.of(PLAYER.id()));

            assertTrue(host(hostRequest()));

            verify(gameRegistry).create(TITLE, MAP_NAME, gameDetails(new Visibility.Public(Set.of(PLAYER.id()))));
        }

        @Test
        void testPrivateGameVisibleToFriends() {
            when(gameMessageHandlerRepository.loadFriendsAndFoes(HOST.id(),
                                                                 FriendOrFoeEntity.Status.FRIEND)).thenReturn(
                    List.of(PLAYER.id()));

            assertTrue(host(hostRequest(TITLE, MAP_NAME, null, GameVisibility.PRIVATE)));

            verify(gameRegistry).create(TITLE, MAP_NAME, gameDetails(new Visibility.Private(Set.of(PLAYER.id()))));
        }

        @Test
        void testBlankTitleRejected() {
            assertRejectedBeforeLaunching(hostRequest(" ", MAP_NAME, null, GameVisibility.PUBLIC), "title_empty");
        }

        @Test
        void testNonAsciiTitleRejected() {
            assertRejectedBeforeLaunching(hostRequest("título", MAP_NAME, null, GameVisibility.PUBLIC),
                                          "title_not_ascii");
        }

        @ParameterizedTest
        @ValueSource(strings = {"..", "../../evil", "..\\..\\evil", "scmp_007?query"})
        void testInvalidMapNameRejected(@SkipInject String mapName) {
            assertRejectedBeforeLaunching(hostRequest(TITLE, mapName, null, GameVisibility.PUBLIC),
                                          "invalid_map_name");
        }

        @Test
        void testLegacyMapNameAccepted() {
            assertTrue(host(hostRequest(TITLE, "gap of rohan.v0001", null, GameVisibility.PUBLIC)));

            verify(gameRegistry).create(TITLE, "gap of rohan.v0001", gameDetails(new Visibility.Public(Set.of())));
        }

        @Test
        void testUnknownFeaturedModRejected() {
            assertRejectedBeforeLaunching(hostRequest(TITLE, MAP_NAME, "unknown", GameVisibility.PUBLIC),
                                          "unknown_featured_mod");
        }

        @Test
        void testUnknownLeaderboardRejected() {
            when(gameObjectRepository.loadLeaderboard(GLOBAL.id())).thenReturn(null);

            assertRejectedBeforeLaunching(hostRequest(), "unknown_leaderboard");
        }

        @Test
        void testUnknownHostRejected() {
            when(gameObjectRepository.loadPlayer(HOST.id())).thenReturn(null);

            assertRejectedBeforeLaunching(hostRequest(), "unknown_player");
        }

        @Test
        void testHostNotReadyRejected() {
            when(playerGameStates.tryPrepareStart(HOST.id(), GameType.PlayerControlled.CUSTOM, HOST_LAUNCH_ID))
                    .thenReturn(false);

            assertFalse(host(hostRequest()));

            verifyHostFailed("player_not_ready");
            verify(gameRegistry, never()).create(any(), any(), any());
            verify(playerGameStates, never()).start(any(), any(), any());
        }

        @Test
        void testLaunchFailureClosesGame() {
            when(playerGameStates.start(gameHandler, HOST_LAUNCH_DETAILS, HOST_LAUNCH_ID)).thenReturn(false);

            assertFalse(host(hostRequest()));

            verify(gameHandler).closeGame();
            verifyHostFailed("player_not_ready");
        }
    }

    @Nested
    class JoinGame {

        @BeforeEach
        void setUp() {
            stubJoinSucceeds();
        }

        private void assertRejectedBeforeLaunching(String reason) {
            assertFalse(player(joinRequest()));

            verifyJoinFailed(reason);
            verify(playerGameStates, never()).start(any(), any(), any());
        }

        @Test
        void testJoinGame() {
            assertTrue(player(joinRequest()));

            verify(playerGameStates).start(gameHandler, PLAYER_LAUNCH_DETAILS, null);
            verifyNoInteractions(outboundEmitter);
        }

        private GameJoinLogEntity loggedJoin() {
            ArgumentCaptor<GameJoinLogEntity> captor = ArgumentCaptor.captor();
            verify(gameMessageHandlerRepository).insertJoinLog(captor.capture());
            return captor.getValue();
        }

        @Test
        void testJoinIsLogged() {
            player(joinRequest());

            GameJoinLogEntity joinLog = loggedJoin();
            assertEquals(PLAYER.id(), joinLog.getPlayerId());
            assertEquals(GAME_ID, joinLog.getGameId());
        }

        @Test
        void testRejectedJoinIsLogged() {
            when(gameRegistry.get(GAME_ID)).thenReturn(null);

            player(joinRequest());

            assertEquals(GAME_ID, loggedJoin().getGameId());
        }

        @Test
        void testJoinLogFailureDoesNotStopJoin() {
            doThrow(new IllegalStateException("database down")).when(gameMessageHandlerRepository)
                                                               .insertJoinLog(any());

            assertTrue(player(joinRequest()));

            verify(playerGameStates).start(gameHandler, PLAYER_LAUNCH_DETAILS, null);
        }

        @Test
        void testJoinCheckedWithPlayerRating() {
            LeaderboardRating rating = new LeaderboardRating(GLOBAL.id(), 1500, 50);
            when(gameMessageHandlerRepository.loadPlayerRating(PLAYER.id(), GLOBAL.id())).thenReturn(
                    Optional.of(rating));
            when(gameHandler.checkJoin(eq(PLAYER.id()), eq(PASSWORD), any())).thenAnswer(invocation -> {
                Function<Leaderboard, LeaderboardRating> ratingFunction = invocation.getArgument(2);
                return rating.equals(ratingFunction.apply(GLOBAL)) ?
                       GameHandler.JoinCheck.JOINABLE :
                       GameHandler.JoinCheck.NOT_ELIGIBLE;
            });

            assertTrue(player(joinRequest()));
        }

        @Test
        void testUnknownPlayerRejected() {
            when(gameObjectRepository.loadPlayer(PLAYER.id())).thenReturn(null);

            assertRejectedBeforeLaunching("unknown_player");
        }

        @Test
        void testMissingGameRejected() {
            when(gameRegistry.get(GAME_ID)).thenReturn(null);

            assertRejectedBeforeLaunching("host_left_game");
        }

        @Test
        void testNotJoinableRejected() {
            stubJoinCheck(GameHandler.JoinCheck.NOT_JOINABLE);

            assertRejectedBeforeLaunching("game_not_ready");
        }

        @Test
        void testBadPasswordRejected() {
            stubJoinCheck(GameHandler.JoinCheck.WRONG_PASSWORD);

            assertRejectedBeforeLaunching("bad_password");
        }

        @Test
        void testNotVisibleRejected() {
            stubJoinCheck(GameHandler.JoinCheck.NOT_ELIGIBLE);

            assertRejectedBeforeLaunching("not_eligible");
        }

        @Test
        void testPlayerNotReadyRejected() {
            when(playerGameStates.start(gameHandler, PLAYER_LAUNCH_DETAILS, null)).thenReturn(false);

            assertFalse(player(joinRequest()));

            verifyJoinFailed("player_not_ready");
            verify(gameHandler, never()).closeGame();
        }
    }

    @Nested
    class RestoreGame {

        @BeforeEach
        void setUp() {
            stubRestoreSucceeds();
        }

        @Test
        void testRestore() {
            assertTrue(player(restoreRequest()));

            verify(gameHandler).updatePlayerSession(PLAYER.id(), PLAYER_SESSION_ID);
            verify(playerGameStates, never()).onPlayerLeftGame(any());
            verifyNoInteractions(outboundEmitter);
        }

        @Test
        void testMissingGameRejected() {
            when(gameRegistry.get(GAME_ID)).thenReturn(null);

            assertFalse(player(restoreRequest()));

            verifyRestoreFailed("game_not_found");
            verify(playerGameStates, never()).tryRestore(anyInt(), anyInt());
        }

        @Test
        void testPlayerNotReadyRejected() {
            when(playerGameStates.tryRestore(PLAYER.id(), GAME_ID)).thenReturn(false);

            assertFalse(player(restoreRequest()));

            verifyRestoreFailed("player_not_ready");
            verify(gameHandler, never()).updatePlayerSession(anyInt(), anyLong());
        }

        @Test
        void testPlayerNotInGameRemovesPlaying() {
            when(gameHandler.updatePlayerSession(PLAYER.id(), PLAYER_SESSION_ID)).thenReturn(
                    GameHandler.RestoreResult.NOT_IN_GAME);

            assertFalse(player(restoreRequest()));

            verifyRestoreFailed("not_in_game");
            verify(playerGameStates).onPlayerLeftGame(new GamePlayerEvent.Left(GAME_ID, PLAYER.id()));
        }

        @Test
        void testEndedPlayerRejectedAndKeepsPlaying() {
            when(gameHandler.updatePlayerSession(PLAYER.id(), PLAYER_SESSION_ID)).thenReturn(
                    GameHandler.RestoreResult.ENDED);

            assertFalse(player(restoreRequest()));

            verifyRestoreFailed("player_ended");
            verify(playerGameStates, never()).onPlayerLeftGame(any());
        }
    }

    @Nested
    class Metrics {

        private void receive(long sessionId, GamePlayer player, GameMessage.Client message) {
            gameMessageHandler.handleRequest(new InboundGameMessage<>(sessionId, player.id(), message));
        }

        private void assertRecorded(String type, boolean success) {
            verify(gameMetrics).recordGameAction(type, success);
            verifyNoMoreInteractions(gameMetrics);
        }

        @Test
        void testSuccessfulHostRecorded() {
            stubHostSucceeds();

            receive(HOST_SESSION_ID, HOST, hostRequest());

            assertRecorded("host", true);
        }

        @Test
        void testFailedHostRecorded() {
            receive(HOST_SESSION_ID, HOST, hostRequest(" ", MAP_NAME, null, GameVisibility.PUBLIC));

            assertRecorded("host", false);
        }

        @Test
        void testSuccessfulJoinRecorded() {
            stubJoinSucceeds();

            receive(PLAYER_SESSION_ID, PLAYER, joinRequest());

            assertRecorded("join", true);
        }

        @Test
        void testFailedJoinRecorded() {
            receive(PLAYER_SESSION_ID, PLAYER, joinRequest());

            assertRecorded("join", false);
        }

        @Test
        void testSuccessfulRestoreRecorded() {
            stubRestoreSucceeds();

            receive(PLAYER_SESSION_ID, PLAYER, restoreRequest());

            assertRecorded("restore", true);
        }

        @Test
        void testFailedRestoreRecorded() {
            receive(PLAYER_SESSION_ID, PLAYER, restoreRequest());

            assertRecorded("restore", false);
        }

        @Test
        void testExceptionRecordedAsFailureAndRethrown() {
            when(gameObjectRepository.loadPlayer(PLAYER.id())).thenThrow(new IllegalStateException("database down"));
            GameMessage.JoinGameRequest request = joinRequest();

            assertThrows(IllegalStateException.class, () -> receive(PLAYER_SESSION_ID, PLAYER, request));

            assertRecorded("join", false);
        }
    }
}
