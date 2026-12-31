package com.faforever.server.game.instance;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerConnectionStage;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.FAFMap;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.GameOperationResult;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.game.event.GameDesyncEvent;
import com.faforever.server.game.event.GameEvent;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.game.event.GamePlayerEvent;
import com.faforever.server.game.event.GameSnapshotEvent;
import com.faforever.server.game.event.GameTeamkillEvent;
import com.faforever.server.game.event.GameUpdateEvent;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.GameOption;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.LobbyMode;
import com.faforever.server.message.client.dto.OptionValue;
import com.faforever.server.message.client.dto.ResultDetails;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.PlayerGameFilter;
import com.faforever.server.player.dto.LeaderboardRating;
import com.faforever.server.testutil.CallerThreadExecutorService;
import com.faforever.server.testutil.ManualScheduledExecutorService;
import io.micrometer.core.instrument.LongTaskTimer;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import io.quarkus.test.component.TestConfigProperty;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@NullMarked
@QuarkusComponentTest
@TestConfigProperty(key = "faf.service-game.launch-timeout", value = GameHandlerTest.LAUNCH_TIMEOUT_SETTING)
@TestConfigProperty(key = "faf.coop.operation-complete-timeout",
                    value = GameHandlerTest.OPERATION_COMPLETE_TIMEOUT_SETTING)
@TestConfigProperty(key = "faf.lobby.reconnect-timeout", value = GameHandlerTest.LOBBY_RECONNECT_TIMEOUT_SETTING)
class GameHandlerTest {

    /// Longer than the disconnect grace period, so the tests of a service game's other timeouts aren't cut short.
    static final String LAUNCH_TIMEOUT_SETTING = "10m";
    private static final Duration LAUNCH_TIMEOUT = Duration.ofMinutes(10);
    static final String SHORT_LAUNCH_TIMEOUT_SETTING = "1m";
    private static final Duration SHORT_LAUNCH_TIMEOUT = Duration.ofMinutes(1);
    static final String OPERATION_COMPLETE_TIMEOUT_SETTING = "30s";
    private static final Duration OPERATION_COMPLETE_TIMEOUT = Duration.ofSeconds(30);
    /// Shorter than the disconnect grace period, so the tests tell the two apart.
    static final String LOBBY_RECONNECT_TIMEOUT_SETTING = "3m";
    private static final Duration LOBBY_RECONNECT_TIMEOUT = Duration.ofMinutes(3);

    private static final int MAX_BUFFERED_MESSAGES = 2;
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
    private static final FeaturedMod COOP_MOD = new FeaturedMod(2, "coop");
    private static final GameType.ServiceControlled MATCHMAKER = new GameType.ServiceControlled("matchmaker");
    private static final RatingRange NO_RATING_RANGE = new RatingRange(false, null, null);
    private static final Duration PLAYER_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration DISCONNECT_GRACE_PERIOD = Duration.ofMinutes(5);

    private static final SlotHolder.Player HOST_HOLDER = new SlotHolder.Player(HOST.id());
    private static final SlotHolder.Player PLAYER_HOLDER = new SlotHolder.Player(PLAYER.id());
    private static final Set<GamePlayerStats> PLAYER_STATS = Set.of(
            new GamePlayerStats(HOST_HOLDER, 1, HOST_ARMY, TEAM_1, HOST_ARMY, 1),
            new GamePlayerStats(PLAYER_HOLDER, 1, PLAYER_ARMY, TEAM_2, PLAYER_ARMY, 2));
    private static final GameLaunchStats LAUNCH_STATS = new GameLaunchStats(TITLE, new FAFMap.Vault(1, true),
                                                                            GameValidity.VALID,
                                                                            GameVictory.DEMORALIZATION, PLAYER_STATS,
                                                                            Set.of());

    private static final GameSnapshot.Settings SETTINGS_SNAPSHOT = new GameSnapshot.Settings(TITLE, MAP_FOLDER_NAME,
                                                                                             NUM_SLOTS, List.of(),
                                                                                             List.of(), List.of(),
                                                                                             List.of());
    private static final GameSnapshot.Results NO_RESULTS = new GameSnapshot.Results(0, Set.of(), List.of(), List.of(),
                                                                                    List.of(),
                                                                                    false);
    private static final Instant HOSTED_AT = Instant.parse("2026-12-16T10:00:00Z");
    private static final Instant LAUNCHED_AT = Instant.parse("2026-12-16T10:05:00Z");

    private static final ResultDetails.Outcome VICTORY = ResultDetails.Outcome.Known.VICTORY;
    private static final ResultDetails.Outcome DEFEAT = ResultDetails.Outcome.Known.DEFEAT;

    /// The setup the next handler is created with, read by [ExecutorProducer#gameSetup()].
    private static @Nullable GameSetup gameSetup;

    @Inject
    Instance<GameHandler> gameHandlers;
    @SuppressWarnings("NullAway.Init")
    private GameHandler gameHandler;
    @Inject
    ManualScheduledExecutorService scheduledExecutorService;
    @Inject
    RecordedEvents recordedEvents;

    @InjectMock
    GameSettings gameSettings;
    @InjectMock
    GameHandlerMetrics gameMetrics;
    @InjectMock
    Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter;
    @InjectMock
    Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter;

    @BeforeEach
    void setUp() {
        gameSetup = null;
        when(gameMetrics.startGameTimer(any())).thenReturn(mock(LongTaskTimer.Sample.class));
        when(gameSettings.getGameTitle()).thenReturn(TITLE);
        when(gameSettings.getMapFolderName()).thenReturn(MAP_FOLDER_NAME);
        when(gameSettings.getNumSlots()).thenReturn(NUM_SLOTS);
        when(gameSettings.getSimMods()).thenReturn(Map.of());
        when(gameSettings.getTeamPlayerMap()).thenReturn(Map.of());
        // The players registered with the settings name the armies in the JsonStats
        when(gameSettings.getRegisteredPlayerMap()).thenReturn(Map.of(HOST.id(), HOST, PLAYER.id(), PLAYER));
        when(gameSettings.computeLaunchStats()).thenReturn(LAUNCH_STATS);
        when(gameSettings.getGamePlayerStats()).thenReturn(PLAYER_STATS);
        when(gameSettings.snapshot()).thenReturn(SETTINGS_SNAPSHOT);
        doAnswer(invocation -> {
            invocation.<Runnable>getArgument(1).run();
            return null;
        }).when(gameMetrics).timeGpgMessage(any(), any());
    }

    private static GameDetails gameDetails() {
        return gameDetails(new Visibility.Public(Set.of()), null);
    }

    private static GameDetails gameDetails(Visibility visibility, @Nullable String password) {
        return new GameDetails(visibility, password, GLOBAL, GameType.PlayerControlled.CUSTOM, FAF_MOD, HOST,
                               NO_RATING_RANGE);
    }

    private static GameDetails serviceGameDetails() {
        return new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL, MATCHMAKER, FAF_MOD, HOST,
                               NO_RATING_RANGE);
    }

    private static GameDetails coopGameDetails() {
        return new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL, GameType.PlayerControlled.COOP, COOP_MOD,
                               HOST, NO_RATING_RANGE);
    }

    private static final GamePlayerStats HOST_PLAYER_STATS = new GamePlayerStats(HOST_HOLDER, 1, HOST_ARMY, TEAM_1,
                                                                                 HOST_ARMY, 1);
    private static final GamePlayerStats PLAYER_PLAYER_STATS = new GamePlayerStats(PLAYER_HOLDER, 1, PLAYER_ARMY,
                                                                                   TEAM_2, PLAYER_ARMY, 2);
    private static final LocalTime COMPLETION_TIME = LocalTime.of(0, 42, 17);

    private static GameLaunchStats launchStats(GameValidity validity, Set<GamePlayerStats> playerStats) {
        return new GameLaunchStats(TITLE, new FAFMap.Vault(1, true), validity, GameVictory.SANDBOX, playerStats,
                                   Set.of());
    }

    /// Army stats as the game reports them; armies are named after the player or AI.
    private static JsonStatsPayload.ArmyStats armyStats(String name, int lastUpdateTick) {
        return new JsonStatsPayload.ArmyStats(name, JsonStatsPayload.BrainType.Known.HUMAN, Faction.UEF, null,
                                              new JsonStatsPayload.General(10, lastUpdateTick, null, null, null, null,
                                                                           null), Map.of(), null,
                                              new JsonStatsPayload.Resources(null, null, null, null, null));
    }

    private static GPGMessage.JsonStats jsonStats(JsonStatsPayload.ArmyStats... armyStats) {
        return new GPGMessage.JsonStats(new JsonStatsPayload(List.of(armyStats)));
    }

    /// Teamkills reported with an AI, a player not in the game or an id that isn't a number.
    static final List<GPGMessage.TeamkillHappened> IGNORED_TEAMKILLS = List.of(
            new GPGMessage.TeamkillHappened(300, 2, "player", 0, "AI: Rufus"),
            new GPGMessage.TeamkillHappened(300, 0, "AI: Rufus", 1, "host"),
            new GPGMessage.TeamkillHappened(300, 3, "other", 1, "host"),
            new GPGMessage.TeamkillHappened(300, 2, "player", 3, "other"));

    /// The options of a ranked coop game.
    static final List<? extends GameOption<?>> COOP_OPTIONS = List.of(
            new GameOption.Victory(GameOption.Victory.Known.SANDBOX),
                                                         new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.FIXED),
                                                         new GameOption.RevealCivilians(GameOption.TrueFalse.FALSE),
                                                         new GameOption.Difficulty(GameOption.Difficulty.Known.HARD),
                                                         new GameOption.Expansion(GameOption.TrueFalse.TRUE));

    private static long sessionId(GamePlayer player) {
        if (player.equals(HOST)) {
            return HOST_SESSION_ID;
        } else if (player.equals(PLAYER)) {
            return PLAYER_SESSION_ID;
        }
        return OTHER_SESSION_ID;
    }

    private static GPGMessage.GameState gameState(GPGMessage.GameState.Value.Known value) {
        return new GPGMessage.GameState(value);
    }

    private static GPGMessage.GameResult result(int army, ResultDetails.Outcome outcome, int score) {
        return new GPGMessage.GameResult(army, new ResultDetails(outcome, score, List.of()));
    }

    private static OutboundGPGMessage<GPGMessage.Server> gpgTo(GamePlayer player, GPGMessage.Server message) {
        return OutboundGPGMessage.forSession(sessionId(player), message);
    }

    private static GPGMessage.ConnectToPeer connectTo(GamePlayer peer, boolean offer) {
        return new GPGMessage.ConnectToPeer(peer.name(), peer.id(), offer);
    }

    private void initialize() {
        initialize(gameDetails());
    }

    private void initialize(GameDetails gameDetails) {
        initialize(gameDetails, GameSetup.AdditionalDetails.None.INSTANCE);
    }

    private void initialize(GameDetails gameDetails, GameSetup.AdditionalDetails additionalDetails) {
        gameSetup = new GameSetup(GAME_ID, TITLE, MAP_NAME, gameDetails, additionalDetails);
        gameHandler = gameHandlers.get();
    }

    private GameHandler.StartResult launch(GamePlayer player) {
        return gameHandler.startPlayer(new PlayerLaunchDetails.Manual(sessionId(player), player));
    }

    /// Sends a gpg message from the player's original session. The gpg message executor runs on the calling thread, so
    /// the message has been processed by the time this returns.
    private void send(GamePlayer player, GPGMessage.Client content) {
        sendFromSession(sessionId(player), player, content);
    }

    private void sendFromSession(long sessionId, GamePlayer player, GPGMessage.Client content) {
        gameHandler.accept(new InboundGPGMessage<>(sessionId, player.id(), new GPGMessage.Wrapped<>(content)));
    }

    private void disconnect(GamePlayer player) {
        assertTrue(gameHandler.removePlayerSession(sessionId(player), player.id()));
    }

    private void hostLobby() {
        hostLobby(gameDetails());
    }

    private void hostLobby(GameDetails gameDetails) {
        initialize(gameDetails);
        launch(HOST);
        send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));
    }

    private void joinLobby(GamePlayer player) {
        launch(player);
        send(player, gameState(GPGMessage.GameState.Value.Known.LOBBY));
    }

    private void startLiveGame() {
        hostLobby();
        joinLobby(PLAYER);
        send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));
    }

    private boolean isVisibleWithoutRating(GamePlayer player) {
        return gameHandler.isVisibleToPlayer(player.id(), _ -> null);
    }

    /// Checks visibility with a rating function that fails the test if the game needs the player's rating.
    private boolean isVisibleWithoutLookingUpRating(GamePlayer player) {
        return gameHandler.isVisibleToPlayer(player.id(), _ -> {
            throw new AssertionError("Rating should not be looked up");
        });
    }

    /// Checks visibility for a player whose rating has no deviation, so their displayed rating is exactly
    /// `rating`.
    private boolean isVisibleWithRating(GamePlayer player, double rating) {
        return isVisibleWithRating(player, new LeaderboardRating(GLOBAL.id(), rating, 0));
    }

    private boolean isVisibleWithRating(GamePlayer player, LeaderboardRating rating) {
        Function<Leaderboard, @Nullable LeaderboardRating> ratingFunction = leaderboard -> {
            assertEquals(GLOBAL, leaderboard);
            return rating;
        };
        return gameHandler.isVisibleToPlayer(player.id(), ratingFunction);
    }

    private void verifyNoDisconnectFromPeer() {
        verify(gpgEmitter, never()).send(ArgumentMatchers.<OutboundGPGMessage<GPGMessage.Server>>argThat(
                message -> message.message().content() instanceof GPGMessage.DisconnectFromPeer));
    }

    private void establishPeer(GamePlayer player, GamePlayer peer) {
        send(player, new GPGMessage.EstablishedPeer(String.valueOf(peer.id())));
    }

    private GameUpdateEvent lastUpdate() {
        return recordedEvents.ofType(GameUpdateEvent.class).getLast();
    }

    private GameFinishStats finishStats() {
        List<GameLifecycleEvent.Finished> finished = recordedEvents.ofType(GameLifecycleEvent.Finished.class);
        assertEquals(1, finished.size());
        return finished.getFirst().finishStats();
    }

    /// Returns every gpg message sent to the player's original session.
    private List<GPGMessage.Server> gpgMessagesTo(GamePlayer player) {
        ArgumentCaptor<OutboundGPGMessage<GPGMessage.Server>> captor = ArgumentCaptor.captor();
        verify(gpgEmitter, atLeastOnce()).send(captor.capture());
        return captor.getAllValues()
                     .stream()
                     .filter(message -> message.equals(gpgTo(player, message.message().content())))
                     .map(message -> message.message().content())
                     .toList();
    }

    @Nested
    class Initialization {

        @Test
        void testInitialize() {
            initialize();

            assertEquals(GAME_ID, gameHandler.getGameId());
            assertEquals(gameDetails(), gameHandler.getDetails());
            assertEquals(GameHandlerState.INITIALIZING, gameHandler.getState());
            verify(gameMetrics).startGameTimer(gameDetails());
        }

        @Test
        void testInitializedGameIsClosedAndHidden() {
            initialize();

            GameInfo gameInfo = gameHandler.getGameInfo();

            assertEquals(GAME_ID, gameInfo.uid());
            assertEquals(GameStatus.CLOSED, gameInfo.state());
            assertFalse(gameHandler.isJoinable());
            assertFalse(isVisibleWithoutRating(PLAYER));
            assertTrue(recordedEvents.all().isEmpty());
        }

        @Test
        void testHostNotReachingLobbyClosesGame() {
            initialize();
            launch(HOST);

            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, HOST.id())));
            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
        }

        @Test
        void testCloseInitializingGameCancelsIt() {
            initialize();

            gameHandler.closeGame();

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
            assertEquals(GameStatus.CLOSED, lastUpdate().gameInfo().state());
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            verify(gameMetrics).recordGameEnd(gameDetails(), GameHandlerState.INITIALIZING);
        }

        @Test
        void testCloseGameTwiceOnlyClosesOnce() {
            initialize();

            gameHandler.closeGame();
            gameHandler.closeGame();

            assertEquals(1, recordedEvents.ofType(GameLifecycleEvent.Cancelled.class).size());
            verify(gameMetrics).recordGameEnd(any(), any());
        }
    }

    @Nested
    class PasswordMatching {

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
    class JoinChecks {

        private GameHandler.JoinCheck checkJoin(@Nullable String password) {
            return gameHandler.checkJoin(PLAYER.id(), password, _ -> null);
        }

        @Test
        void testHostedLobbyJoinable() {
            hostLobby();

            assertEquals(GameHandler.JoinCheck.JOINABLE, checkJoin(null));
        }

        @Test
        void testGameNotHostedYetNotJoinable() {
            initialize();

            assertEquals(GameHandler.JoinCheck.NOT_JOINABLE, checkJoin(null));
        }

        @Test
        void testWrongPasswordRejected() {
            hostLobby(gameDetails(new Visibility.Public(Set.of()), PASSWORD));

            assertEquals(GameHandler.JoinCheck.WRONG_PASSWORD, checkJoin("wrong"));
            assertEquals(GameHandler.JoinCheck.JOINABLE, checkJoin(PASSWORD));
        }

        @Test
        void testHiddenGameNotEligible() {
            hostLobby(gameDetails(new Visibility.Private(Set.of()), null));

            assertEquals(GameHandler.JoinCheck.NOT_ELIGIBLE, checkJoin(null));
        }

        @Test
        void testNotJoinableCheckedBeforePassword() {
            initialize(gameDetails(new Visibility.Public(Set.of()), PASSWORD));

            assertEquals(GameHandler.JoinCheck.NOT_JOINABLE, checkJoin("wrong"));
        }

        @Test
        void testPasswordCheckedBeforeRating() {
            hostLobby(gameDetails(new Visibility.Public(Set.of()), PASSWORD));

            assertEquals(GameHandler.JoinCheck.WRONG_PASSWORD, gameHandler.checkJoin(PLAYER.id(), "wrong", _ -> {
                throw new AssertionError("Rating should not be looked up");
            }));
        }
    }

    @Nested
    class GameInfoVisibleTo {

        @Test
        void testVisibleGameListed() {
            hostLobby();

            assertEquals(gameHandler.getGameInfo(), gameHandler.getGameInfoVisibleTo(PLAYER.id(), _ -> null));
        }

        @Test
        void testHiddenGameNotListed() {
            hostLobby(gameDetails(new Visibility.Private(Set.of()), null));

            assertNull(gameHandler.getGameInfoVisibleTo(PLAYER.id(), _ -> null));
        }
    }

    @Nested
    class Launch {

        @Test
        void testLaunchPlayerControlledGame() {
            initialize();

            assertEquals(GameHandler.StartResult.STARTED, launch(HOST));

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
        void testStartedPlayerIsRegisteredWithSettings() {
            hostLobby();

            launch(PLAYER);

            verify(gameSettings).registerPlayer(HOST);
            verify(gameSettings).registerPlayer(PLAYER);
        }

        @Test
        void testLaunchCoopGame() {
            initialize(coopGameDetails());

            assertEquals(GameHandler.StartResult.STARTED, launch(HOST));

            verify(lobbyEmitter).send(OutboundGameMessage.forSession(HOST_SESSION_ID,
                                                                     new GameMessage.GameLaunchResponse(GAME_ID, TITLE,
                                                                                                        COOP_MOD.technicalName(),
                                                                                                        LobbyMode.DEFAULT_LOBBY,
                                                                                                        GameType.PlayerControlled.COOP,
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

            assertEquals(GameHandler.StartResult.STARTED, gameHandler.startPlayer(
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
        void testLaunchPlayerAlreadyInGameLeavesConnectionUnchanged() {
            hostLobby();
            joinLobby(PLAYER);
            clearInvocations(lobbyEmitter, gameSettings);

            assertEquals(GameHandler.StartResult.ALREADY_IN_GAME,
                         gameHandler.startPlayer(new PlayerLaunchDetails.Manual(NEW_SESSION_ID, PLAYER)));
            send(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate"));

            verifyNoMoreInteractions(lobbyEmitter);
            verify(gameSettings, never()).registerPlayer(any());
            verify(gpgEmitter).send(gpgTo(PLAYER, new GPGMessage.IceMsg(HOST.id(), "candidate")));
            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
        }

        @Test
        void testLaunchSendFailureRemovesPlayer() {
            hostLobby();
            when(lobbyEmitter.send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>any())).thenThrow(
                    new RuntimeException("not delivered"));

            assertEquals(GameHandler.StartResult.REJECTED, launch(PLAYER));

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
        }

        @Test
        void testPlayerCanLaunchAgainAfterSendFailure() {
            hostLobby();
            when(lobbyEmitter.send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>any())).thenThrow(
                    new RuntimeException("not delivered")).thenReturn(null);
            launch(PLAYER);

            assertEquals(GameHandler.StartResult.STARTED, launch(PLAYER));
        }

        @Test
        void testHostLaunchSendFailureClosesGame() {
            initialize();
            when(lobbyEmitter.send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>any())).thenThrow(
                    new RuntimeException("not delivered"));

            assertEquals(GameHandler.StartResult.REJECTED, launch(HOST));

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
        }

        @Test
        void testLaunchIntoLiveGameFails() {
            startLiveGame();

            assertEquals(GameHandler.StartResult.REJECTED, launch(OTHER));

            verify(lobbyEmitter, never()).send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>argThat(
                    message -> message.equals(OutboundGameMessage.forSession(OTHER_SESSION_ID, message.message()))));
        }

        @Test
        void testLaunchIntoClosedGameFails() {
            hostLobby();
            gameHandler.closeGame();

            assertEquals(GameHandler.StartResult.REJECTED, launch(PLAYER));
        }
    }

    @Nested
    class Lobby {

        @Test
        void testUnknownGpgMessageCounted() {
            hostLobby();

            send(HOST, new GPGMessage.Unknown("Foo", List.of()));

            verify(gameMetrics).gpgMessageUnknown();
            verify(gameMetrics, never()).gpgMessageInvalid();
        }

        @Test
        void testInvalidGpgMessageCounted() {
            hostLobby();

            send(HOST, new GPGMessage.Invalid("GameState", List.of()));

            verify(gameMetrics).gpgMessageInvalid();
            verify(gameMetrics, never()).gpgMessageUnknown();
        }

        @Test
        void testHostReachingLobbyHostsGame() {
            initialize();
            launch(HOST);
            scheduledExecutorService.advance(Duration.ofSeconds(5));
            Instant hostedAt = scheduledExecutorService.instant();

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.HostGame(MAP_FOLDER_NAME)));
            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
            assertTrue(gameHandler.isJoinable());
            GameInfo gameInfo = lastUpdate().gameInfo();
            assertEquals(GameStatus.OPEN, gameInfo.state());
            assertEquals(hostedAt, gameInfo.hostedAt());
            assertEquals(gameInfo, gameHandler.getGameInfo());
        }

        @Test
        void testCoopLobbyIsJoinableAndListedAsCoop() {
            hostLobby(coopGameDetails());

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
            assertTrue(gameHandler.isJoinable());
            GameInfo gameInfo = lastUpdate().gameInfo();
            assertEquals(GameType.PlayerControlled.COOP, gameInfo.gameType());
            assertEquals(COOP_MOD.technicalName(), gameInfo.featuredMod());
        }

        @ParameterizedTest
        @FieldSource("com.faforever.server.game.instance.GameHandlerTest#COOP_OPTIONS")
        void testCoopGameOptionPassedToSettings(@SkipInject GameOption<?> option) {
            hostLobby(coopGameDetails());

            send(HOST, option);

            verify(gameSettings).processGameSetting(option);
        }

        @ParameterizedTest
        @FieldSource("com.faforever.server.game.instance.GameHandlerTest#COOP_OPTIONS")
        void testCoopGameOptionFromPlayerIgnored(@SkipInject GameOption<?> option) {
            hostLobby(coopGameDetails());
            joinLobby(PLAYER);

            send(PLAYER, option);

            verify(gameSettings, never()).processGameSetting(option);
        }

        @Test
        void testServiceControlledGameNotJoinable() {
            hostLobby(new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL, MATCHMAKER, FAF_MOD, HOST,
                                      NO_RATING_RANGE));

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
            assertFalse(gameHandler.isJoinable());
        }

        @Test
        void testGameInfoOnlyCountsPlayersConnectedToGame() {
            when(gameSettings.getTeamPlayerMap()).thenReturn(Map.of(TEAM_1, Set.of(HOST.id(), PLAYER.id())));
            Instant hostedAt = scheduledExecutorService.instant();
            hostLobby();
            launch(PLAYER);

            assertEquals(new GameInfo(GAME_ID, TITLE, HOST.name(), GameType.PlayerControlled.CUSTOM, NUM_SLOTS, 1,
                                      GameVisibility.PUBLIC, false, GameStatus.OPEN, FAF_MOD.technicalName(),
                                      GLOBAL.technicalName(), Map.of(), MAP_FOLDER_NAME, hostedAt, null, null, null,
                                      false, Map.of(TEAM_1, Set.of(HOST.name())),
                                      Set.of(new GameInfo.Team(TEAM_1, Set.of(HOST.id())))), gameHandler.getGameInfo());

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            assertEquals(2, gameHandler.getGameInfo().numPlayers());
        }

        @Test
        void testGameInfoForPrivatePasswordedGame() {
            initialize(gameDetails(new Visibility.Private(Set.of()), PASSWORD));

            GameInfo gameInfo = gameHandler.getGameInfo();

            assertEquals(GameVisibility.PRIVATE, gameInfo.visibility());
            assertTrue(gameInfo.passwordProtected());
        }

        @Test
        void testPlayerJoinsHostedGame() {
            hostLobby();

            joinLobby(PLAYER);

            verify(gpgEmitter).send(gpgTo(PLAYER, new GPGMessage.JoinGame(HOST.name(), HOST.id())));
            verify(gpgEmitter).send(gpgTo(HOST, connectTo(PLAYER, true)));
        }

        @Test
        void testPlayerJoinWaitsForHostToHost() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(gpgEmitter, never()).send(gpgTo(PLAYER, new GPGMessage.JoinGame(HOST.name(), HOST.id())));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(gpgEmitter).send(gpgTo(PLAYER, new GPGMessage.JoinGame(HOST.name(), HOST.id())));
            verify(gpgEmitter).send(gpgTo(HOST, connectTo(PLAYER, true)));
        }

        @Test
        void testJoiningPlayerConnectsToJoinedPeers() {
            hostLobby();
            joinLobby(PLAYER);

            joinLobby(OTHER);

            verify(gpgEmitter).send(gpgTo(OTHER, connectTo(PLAYER, true)));
            verify(gpgEmitter).send(gpgTo(PLAYER, connectTo(OTHER, false)));
        }

        @Test
        void testJoiningPlayerSkipsPeersStillConnecting() {
            hostLobby();
            launch(PLAYER);

            joinLobby(OTHER);

            verify(gpgEmitter, never()).send(gpgTo(OTHER, connectTo(PLAYER, true)));
            verify(gpgEmitter, never()).send(gpgTo(PLAYER, connectTo(OTHER, false)));
        }

        @Test
        void testPlayersWaitingForHostConnectToEachOtherOnce() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            launch(OTHER);
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));
            send(OTHER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            List<GPGMessage.Server> peerConnections = new java.util.ArrayList<>();
            gpgMessagesTo(PLAYER).stream().filter(connectTo(OTHER, true)::equals).forEach(peerConnections::add);
            gpgMessagesTo(PLAYER).stream().filter(connectTo(OTHER, false)::equals).forEach(peerConnections::add);
            gpgMessagesTo(OTHER).stream().filter(connectTo(PLAYER, true)::equals).forEach(peerConnections::add);
            gpgMessagesTo(OTHER).stream().filter(connectTo(PLAYER, false)::equals).forEach(peerConnections::add);
            assertEquals(2, peerConnections.size(),
                         () -> "Expected one offer and one answer but got " + peerConnections);
            assertEquals(1, peerConnections.stream()
                                           .filter(message -> ((GPGMessage.ConnectToPeer) message).offer())
                                           .count());
        }

        @Test
        void testPlayerLeavingBeforeHostHostsIsNotJoined() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(gpgEmitter, never()).send(gpgTo(PLAYER, new GPGMessage.JoinGame(HOST.name(), HOST.id())));
            verify(gpgEmitter, never()).send(gpgTo(HOST, connectTo(PLAYER, true)));
        }

        @Test
        void testWaitingPlayerIsToldWhenHostLeaves() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            verify(lobbyEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                     new GameMessage.GameJoinFailed(null,
                                                                                                    "host_left_game",
                                                                                                    GAME_ID)));
            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testHostWhoLeftPrivateGameSeesItClosed() {
            hostLobby(gameDetails(new Visibility.Private(Set.of()), null));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            GameUpdateEvent closedUpdate = lastUpdate();
            assertEquals(GameStatus.CLOSED, closedUpdate.gameInfo().state());
            assertTrue(closedUpdate.playerGameFilter().isVisible(HOST.id(), _ -> null));
        }

        @Test
        void testClosedPrivateGameVisibleToAll() {
            hostLobby(gameDetails(new Visibility.Private(Set.of()), null));
            joinLobby(PLAYER);

            gameHandler.closeGame();

            GameUpdateEvent closedUpdate = lastUpdate();
            assertEquals(GameStatus.CLOSED, closedUpdate.gameInfo().state());
            assertSame(PlayerGameFilter.VISIBLE_TO_ALL, closedUpdate.playerGameFilter());
            assertTrue(isVisibleWithoutLookingUpRating(OTHER));
        }

        @Test
        void testHostLeavingBeforeHostingClosesGameWithConnectingPlayers() {
            initialize();
            launch(HOST);
            launch(PLAYER);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verify(lobbyEmitter, never()).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                              new GameMessage.GameJoinFailed(null,
                                                                                                             "host_left_game",
                                                                                                             GAME_ID)));
        }

        @Test
        void testPlayerWhoLeftWhileWaitingIsNotToldHostLeft() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            verify(lobbyEmitter, never()).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                              new GameMessage.GameJoinFailed(null,
                                                                                                             "host_left_game",
                                                                                                             GAME_ID)));
        }

        @Test
        void testHostGameSettingIsApplied() {
            hostLobby();
            int updatesBefore = recordedEvents.ofType(GameUpdateEvent.class).size();
            GameOption.Title setting = new GameOption.Title("new title");

            send(HOST, setting);

            verify(gameSettings).processGameSetting(setting);
            assertEquals(updatesBefore + 1, recordedEvents.ofType(GameUpdateEvent.class).size());
        }

        @Test
        void testNonHostGameSettingIsIgnored() {
            hostLobby();
            joinLobby(PLAYER);

            send(PLAYER, new GameOption.Title("new title"));

            verify(gameSettings, never()).processGameSetting(any());
        }

        @Test
        void testGameSettingBeforeLobbyIsIgnored() {
            initialize();
            launch(HOST);

            send(HOST, new GameOption.Title("new title"));

            verify(gameSettings, never()).processGameSetting(any());
        }

        @Test
        void testIceMessageForwardedToReceiver() {
            hostLobby();
            joinLobby(PLAYER);

            send(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate"));

            verify(gpgEmitter).send(gpgTo(PLAYER, new GPGMessage.IceMsg(HOST.id(), "candidate")));
        }

        @Test
        void testIceMessageForUnknownReceiverIgnored() {
            hostLobby();

            send(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate"));

            verify(gpgEmitter, never()).send(gpgTo(PLAYER, new GPGMessage.IceMsg(HOST.id(), "candidate")));
        }

        @Test
        void testIceMessageUsesUpdatedSession() {
            hostLobby();
            joinLobby(PLAYER);

            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            send(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate"));

            verify(gpgEmitter).send(
                    OutboundGPGMessage.forSession(NEW_SESSION_ID, new GPGMessage.IceMsg(HOST.id(), "candidate")));
        }

        @Test
        void testMessageFromReplacedSessionIgnored() {
            hostLobby();
            joinLobby(PLAYER);
            gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID);

            sendFromSession(PLAYER_SESSION_ID, PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
        }

        @Test
        void testMessagesFromNewSessionReplayedWhenRestored() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(PLAYER);

            sendFromSession(NEW_SESSION_ID, PLAYER, new GPGMessage.IceMsg(HOST.id(), "first"));
            sendFromSession(NEW_SESSION_ID, PLAYER, new GPGMessage.IceMsg(HOST.id(), "second"));
            verify(gpgEmitter, never()).send(gpgTo(HOST, new GPGMessage.IceMsg(PLAYER.id(), "first")));

            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));

            InOrder inOrder = inOrder(gpgEmitter);
            inOrder.verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.IceMsg(PLAYER.id(), "first")));
            inOrder.verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.IceMsg(PLAYER.id(), "second")));
        }

        @Test
        void testMessagesFromOtherSessionNotReplayedWhenRestored() {
            hostLobby();
            joinLobby(PLAYER);

            sendFromSession(OTHER_SESSION_ID, PLAYER, new GPGMessage.IceMsg(HOST.id(), "candidate"));
            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));

            verify(gpgEmitter, never()).send(gpgTo(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate")));
        }

        @Test
        @TestConfigProperty(key = "faf.max-message-queue-size", value = "" + GameHandlerTest.MAX_BUFFERED_MESSAGES)
        void testBufferedMessagesReplayedOnlyOnce() {
            hostLobby();
            joinLobby(PLAYER);

            sendFromSession(NEW_SESSION_ID, PLAYER, new GPGMessage.IceMsg(HOST.id(), "candidate"));
            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));

            verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate")));
        }

        @Test
        @TestConfigProperty(key = "faf.max-message-queue-size", value = "" + GameHandlerTest.MAX_BUFFERED_MESSAGES)
        void testMessagesFromUnrecognizedSessionBeyondLimitDropped() {
            hostLobby();
            joinLobby(PLAYER);

            for (int i = 0; i <= MAX_BUFFERED_MESSAGES; i++) {
                sendFromSession(NEW_SESSION_ID, PLAYER, new GPGMessage.IceMsg(HOST.id(), "candidate" + i));
            }
            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));

            for (int i = 0; i < MAX_BUFFERED_MESSAGES; i++) {
                verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate" + i)));
            }
            verify(gpgEmitter, never()).send(
                    gpgTo(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate" + MAX_BUFFERED_MESSAGES)));
        }

        @Test
        void testUpdateSessionForPlayerNotInGame() {
            hostLobby();

            assertEquals(GameHandler.RestoreResult.NOT_IN_GAME,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
        }

        @Test
        void testRemoveSessionForPlayerNotInGame() {
            hostLobby();

            assertFalse(gameHandler.removePlayerSession(PLAYER_SESSION_ID, PLAYER.id()));
        }

        @Test
        void testRemoveOldSessionIgnored() {
            hostLobby();
            joinLobby(PLAYER);
            gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID);

            assertFalse(gameHandler.removePlayerSession(PLAYER_SESSION_ID, PLAYER.id()));
        }

        @Test
        void testPlayerNotReachingLobbyIsRemoved() {
            hostLobby();
            launch(PLAYER);

            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verify(gameSettings).removePlayer(PLAYER.id());
            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
        }

        @Test
        void testPlayerReachingLobbyIsNotTimedOut() {
            hostLobby();
            joinLobby(PLAYER);

            scheduledExecutorService.advance(PLAYER_TIMEOUT.multipliedBy(2));

            assertTrue(recordedEvents.ofType(GamePlayerEvent.Left.class).isEmpty());
        }

        @Test
        void testPlayerLeavingLobbyDisconnectsPeers() {
            hostLobby();
            joinLobby(PLAYER);
            joinLobby(OTHER);

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verify(gameSettings).removePlayer(PLAYER.id());
            verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.DisconnectFromPeer(PLAYER.id())));
            verify(gpgEmitter).send(gpgTo(OTHER, new GPGMessage.DisconnectFromPeer(PLAYER.id())));
            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
        }

        @Test
        void testConnectingPlayerLeavingDoesNotDisconnectPeers() {
            hostLobby();
            joinLobby(OTHER);
            launch(PLAYER);

            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verifyNoDisconnectFromPeer();
        }

        @Test
        void testPlayerWaitingForHostLeavingDoesNotDisconnectPeers() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            launch(OTHER);
            send(OTHER, gameState(GPGMessage.GameState.Value.Known.LOBBY));
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verifyNoDisconnectFromPeer();
        }

        @Test
        void testJoinedPlayerLeavingOnlyDisconnectsJoinedPeers() {
            hostLobby();
            joinLobby(PLAYER);
            launch(OTHER);

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.DisconnectFromPeer(PLAYER.id())));
            verify(gpgEmitter, never()).send(gpgTo(OTHER, new GPGMessage.DisconnectFromPeer(PLAYER.id())));
        }

        @Test
        void testHostLeavingLobbyClosesGame() {
            hostLobby();
            joinLobby(PLAYER);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, HOST.id())));
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(GameStatus.CLOSED, lastUpdate().gameInfo().state());
        }

        @Test
        void testCloseGameReleasesRemainingPlayers() {
            hostLobby();
            joinLobby(PLAYER);

            gameHandler.closeGame();

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, HOST.id())));
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            assertEquals(GameStatus.CLOSED, lastUpdate().gameInfo().state());
        }

        @Test
        void testClosingGameDoesNotDisconnectPeersOrPublishPerPlayer() {
            hostLobby();
            joinLobby(PLAYER);
            joinLobby(OTHER);
            int updatesBefore = recordedEvents.ofType(GameUpdateEvent.class).size();

            gameHandler.closeGame();

            verify(gpgEmitter, never()).send(ArgumentMatchers.<OutboundGPGMessage<GPGMessage.Server>>argThat(
                    message -> message.message().content() instanceof GPGMessage.DisconnectFromPeer));
            assertEquals(updatesBefore + 1, recordedEvents.ofType(GameUpdateEvent.class).size());
            assertEquals(GameStatus.CLOSED, lastUpdate().gameInfo().state());
            assertEquals(3, recordedEvents.ofType(GamePlayerEvent.Left.class).size());
        }

        @Test
        void testClosingGameStopsTimeoutsOfConnectingPlayers() {
            hostLobby();
            launch(PLAYER);

            gameHandler.closeGame();
            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            assertEquals(1, recordedEvents.ofType(GamePlayerEvent.Left.class)
                                          .stream()
                                          .filter(left -> left.playerId() == PLAYER.id())
                                          .count());
        }

        @Test
        void testClosingGameTellsPlayersWaitingForHost() {
            initialize();
            launch(HOST);
            launch(PLAYER);
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            gameHandler.closeGame();

            verify(lobbyEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                     new GameMessage.GameJoinFailed(null,
                                                                                                    "host_left_game",
                                                                                                    GAME_ID)));
            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testSessionChangesAfterCloseAreRejected() {
            hostLobby();
            joinLobby(PLAYER);
            gameHandler.closeGame();

            assertEquals(GameHandler.RestoreResult.NOT_IN_GAME,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            assertFalse(gameHandler.removePlayerSession(PLAYER_SESSION_ID, PLAYER.id()));
        }

        @Test
        void testMessagesAfterCloseAreDropped() {
            hostLobby();
            gameHandler.closeGame();
            clearInvocations(gameSettings);

            send(HOST, new GameOption.Title("new title"));

            verify(gameSettings, never()).processGameSetting(any());
        }

        @Test
        void testFailedMessageDoesNotStopProcessing() {
            hostLobby();

            send(PLAYER, new GameOption.Title("from player not in game"));
            GameOption.Title setting = new GameOption.Title("new title");
            send(HOST, setting);

            verify(gameSettings).processGameSetting(setting);
        }

        @Test
        void testNonHostLaunchingIgnored() {
            hostLobby();
            joinLobby(PLAYER);

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Launched.class).isEmpty());
        }

        @Test
        void testLaunchingBeforeLobbyIgnored() {
            initialize();
            launch(HOST);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertEquals(GameHandlerState.INITIALIZING, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Launched.class).isEmpty());
        }
    }

    @Nested
    class FailedLaunch {

        @Test
        void testPlayerLeavingServiceGameLobbyCancelsIt() {
            hostLobby(serviceGameDetails());
            joinLobby(PLAYER);
            joinLobby(OTHER);

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(PLAYER.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, HOST.id())));
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, OTHER.id())));
        }

        @Test
        void testPlayerGameEndedInServiceGameLobbyCancelsIt() {
            hostLobby(serviceGameDetails());
            joinLobby(PLAYER);

            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(PLAYER.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testPlayerNotReachingServiceGameLobbyCancelsIt() {
            hostLobby(serviceGameDetails());
            launch(PLAYER);

            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(PLAYER.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testHostLeavingServiceGameBeforeHostingCancelsIt() {
            initialize(serviceGameDetails());
            launch(HOST);
            launch(PLAYER);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(HOST.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testHostDisconnectedFromServiceGameLobbyIsFailed() {
            hostLobby(serviceGameDetails());
            joinLobby(PLAYER);

            disconnect(HOST);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD);

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(HOST.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testPlayerLaunchSendFailureCancelsServiceGameWithoutFailingThem() {
            hostLobby(serviceGameDetails());
            when(lobbyEmitter.send(ArgumentMatchers.<OutboundGameMessage<GameMessage.Server>>any())).thenThrow(
                    new RuntimeException("not delivered"));

            assertEquals(GameHandler.StartResult.REJECTED, launch(PLAYER));

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testPlayerLeavingLiveServiceGameKeepsItOpen() {
            hostLobby(serviceGameDetails());
            joinLobby(PLAYER);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
        }

        @Test
        void testPlayerLeavingCustomGameLobbyIsNotFailed() {
            hostLobby();
            joinLobby(PLAYER);
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }
    }

    @Nested
    class LaunchTimeout {

        private void serviceLobby() {
            hostLobby(serviceGameDetails());
            joinLobby(PLAYER);
            joinLobby(OTHER);
        }

        @Test
        void testServiceGameNotLaunchedInTimeFailsPlayersNotFullyConnected() {
            serviceLobby();
            establishPeer(HOST, PLAYER);
            establishPeer(HOST, OTHER);
            establishPeer(PLAYER, HOST);
            establishPeer(PLAYER, OTHER);
            establishPeer(OTHER, HOST);

            scheduledExecutorService.advance(LAUNCH_TIMEOUT);

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(OTHER.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testServiceGameStaysOpenUntilLaunchTimeout() {
            serviceLobby();

            scheduledExecutorService.advance(LAUNCH_TIMEOUT.minusSeconds(1));

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
        }

        @Test
        void testLostPeerConnectionFailsPlayer() {
            hostLobby(serviceGameDetails());
            joinLobby(PLAYER);
            establishPeer(HOST, PLAYER);
            establishPeer(PLAYER, HOST);

            send(PLAYER, new GPGMessage.DisconnectedPeer(String.valueOf(HOST.id())));
            scheduledExecutorService.advance(LAUNCH_TIMEOUT);

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(PLAYER.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testUnconnectedPlayersAreAllFailed() {
            serviceLobby();

            scheduledExecutorService.advance(LAUNCH_TIMEOUT);

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(HOST.id(), PLAYER.id(),
                                                                                  OTHER.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        /// The joined players can't connect to a player who never joined, so only that player is failed.
        @Test
        @TestConfigProperty(key = "faf.service-game.launch-timeout",
                            value = GameHandlerTest.SHORT_LAUNCH_TIMEOUT_SETTING)
        void testPlayerNotJoinedIsFailedButJoinedPlayersAreNot() {
            hostLobby(serviceGameDetails());
            launch(PLAYER);

            scheduledExecutorService.advance(SHORT_LAUNCH_TIMEOUT);

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(PLAYER.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testLaunchedServiceGameIsNotCancelled() {
            hostLobby(serviceGameDetails());
            joinLobby(PLAYER);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            scheduledExecutorService.advance(LAUNCH_TIMEOUT);

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Cancelled.class).isEmpty());
        }

        @Test
        void testCustomGameHasNoLaunchTimeout() {
            hostLobby();
            joinLobby(PLAYER);

            scheduledExecutorService.advance(LAUNCH_TIMEOUT);

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
        }

        @Test
        void testPeerConnectionsOfPlayerWhoLeftAreForgotten() {
            hostLobby();
            joinLobby(PLAYER);
            establishPeer(HOST, PLAYER);
            establishPeer(PLAYER, HOST);

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(List.of(), recordedEvents.ofType(GameSnapshotEvent.class).getLast().snapshot()
                                                  .peerConnections());
        }
    }

    @Nested
    class DisconnectedPlayers {

        @Test
        void testHostDisconnectedFromLobbyClosesGameAfterGracePeriod() {
            hostLobby();
            joinLobby(PLAYER);

            disconnect(HOST);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.minusSeconds(1));

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());

            scheduledExecutorService.advance(Duration.ofSeconds(1));

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testHostReconnectingToLobbyKeepsGameOpen() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(HOST);

            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(HOST.id(), NEW_SESSION_ID));
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.multipliedBy(2));

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.class).isEmpty());
        }

        @Test
        void testNonHostDisconnectedFromLobbyKeepsGameOpen() {
            hostLobby();
            joinLobby(PLAYER);

            disconnect(PLAYER);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.multipliedBy(2));

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.class).isEmpty());
        }

        @Test
        void testNonHostNotReconnectingToLobbyIsRemoved() {
            hostLobby();
            joinLobby(PLAYER);

            disconnect(PLAYER);
            scheduledExecutorService.advance(LOBBY_RECONNECT_TIMEOUT.minusSeconds(1));

            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));

            scheduledExecutorService.advance(Duration.ofSeconds(1));

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verify(gameSettings).removePlayer(PLAYER.id());
            verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.DisconnectFromPeer(PLAYER.id())));
            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
        }

        @Test
        void testPlayerRestoringConnectionToLobbyIsNotRemoved() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(PLAYER);

            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            scheduledExecutorService.advance(LOBBY_RECONNECT_TIMEOUT.multipliedBy(2));

            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
        }

        @Test
        void testSessionReportedAgainKeepsPlayerInLobby() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(PLAYER);

            gameHandler.refreshPlayerSession(PLAYER.id(), PLAYER_SESSION_ID);
            scheduledExecutorService.advance(LOBBY_RECONNECT_TIMEOUT.multipliedBy(2));

            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
        }

        @Test
        void testDisconnectedPlayerKeptOnceGameLaunched() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(PLAYER);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));
            scheduledExecutorService.advance(LOBBY_RECONNECT_TIMEOUT);

            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
        }

        @Test
        void testPlayerDisconnectedFromServiceGameLobbyIsLeftToLaunchTimeout() {
            hostLobby(serviceGameDetails());
            joinLobby(PLAYER);

            disconnect(PLAYER);
            scheduledExecutorService.advance(LOBBY_RECONNECT_TIMEOUT);

            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
        }

        @Test
        void testReleasingDisconnectedPlayerRemovesThem() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(PLAYER);

            assertTrue(gameHandler.releaseDisconnectedPlayer(PLAYER.id()));

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.DisconnectFromPeer(PLAYER.id())));
            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
        }

        @Test
        void testReleasedPlayerCanJoinLobbyAgainFromNewSession() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(PLAYER);
            gameHandler.releaseDisconnectedPlayer(PLAYER.id());

            assertEquals(GameHandler.StartResult.STARTED,
                         gameHandler.startPlayer(new PlayerLaunchDetails.Manual(NEW_SESSION_ID, PLAYER)));
        }

        @Test
        void testReleasingConnectedPlayerKeepsThem() {
            hostLobby();
            joinLobby(PLAYER);

            assertFalse(gameHandler.releaseDisconnectedPlayer(PLAYER.id()));

            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
        }

        @Test
        void testReleasingPlayerNotInGame() {
            hostLobby();

            assertTrue(gameHandler.releaseDisconnectedPlayer(PLAYER.id()));
        }

        @Test
        void testReleasingDisconnectedHostClosesLobby() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(HOST);

            assertTrue(gameHandler.releaseDisconnectedPlayer(HOST.id()));

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testReleasingDisconnectedPlayerFromLiveGame() {
            startLiveGame();
            disconnect(PLAYER);

            assertTrue(gameHandler.releaseDisconnectedPlayer(PLAYER.id()));

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
        }

        @Test
        void testDisconnectedPlayerMessagesStillProcessed() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(PLAYER);

            send(PLAYER, new GPGMessage.IceMsg(HOST.id(), "candidate"));

            verify(gpgEmitter).send(gpgTo(HOST, new GPGMessage.IceMsg(PLAYER.id(), "candidate")));
        }

        @Test
        void testHostDisconnectTimerDoesNotCloseLaunchedGame() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(HOST);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.multipliedBy(2));

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Closed.class).isEmpty());
        }

        @Test
        void testLaunchingGivesDisconnectedPlayersAFullGracePeriod() {
            hostLobby();
            joinLobby(PLAYER);
            disconnect(HOST);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));
            scheduledExecutorService.advance(Duration.ofMinutes(3));

            disconnect(PLAYER);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.minusSeconds(1));

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());

            scheduledExecutorService.advance(Duration.ofSeconds(1));

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
        }

        @Test
        void testAllPlayersDisconnectedFromLiveGameFinishesAfterGracePeriod() {
            startLiveGame();

            disconnect(HOST);
            disconnect(PLAYER);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.minusSeconds(1));

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());

            scheduledExecutorService.advance(Duration.ofSeconds(1));

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(1, recordedEvents.ofType(GameLifecycleEvent.Finished.class).size());
        }

        @Test
        void testReconnectingPlayerKeepsLiveGameOpen() {
            startLiveGame();
            disconnect(HOST);
            disconnect(PLAYER);

            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.multipliedBy(2));

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
        }

        @Test
        void testLiveGameStaysOpenWhileAnyPlayerConnected() {
            startLiveGame();

            disconnect(HOST);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.multipliedBy(2));

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
        }

        @Test
        void testDisconnectedRemainingPlayerClosesGameAfterOthersEnded() {
            startLiveGame();
            disconnect(PLAYER);

            send(HOST, new GPGMessage.GameEnded());

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());

            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD);

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
        }
    }

    @Nested
    class VisibilityFilter {

        @Test
        void testPublicGameVisibleToAll() {
            hostLobby(gameDetails(new Visibility.Public(Set.of()), null));

            assertTrue(isVisibleWithoutLookingUpRating(PLAYER));
        }

        @Test
        void testPublicGameHiddenFromFoes() {
            hostLobby(gameDetails(new Visibility.Public(Set.of(PLAYER.id())), null));

            assertFalse(isVisibleWithoutRating(PLAYER));
            assertTrue(isVisibleWithoutRating(OTHER));
        }

        @Test
        void testPrivateGameVisibleOnlyToFriends() {
            hostLobby(gameDetails(new Visibility.Private(Set.of(PLAYER.id())), null));

            assertTrue(isVisibleWithoutRating(PLAYER));
            assertFalse(isVisibleWithoutRating(OTHER));
        }

        @Test
        void testGameAlwaysVisibleToPlayersInIt() {
            hostLobby(gameDetails(new Visibility.Private(Set.of()), null));

            assertTrue(isVisibleWithoutLookingUpRating(HOST));
        }

        @Test
        void testLiveGameVisibleToAll() {
            hostLobby(gameDetails(new Visibility.Private(Set.of()), null));

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertTrue(isVisibleWithoutLookingUpRating(OTHER));
        }
    }

    @Nested
    class RatingRangeFilter {

        static final RatingRange ENFORCED_RANGE = new RatingRange(true, 1000, 2000);

        private void hostLobbyWith(Visibility visibility, RatingRange ratingRange) {
            hostLobby(new GameDetails(visibility, null, GLOBAL, GameType.PlayerControlled.CUSTOM, FAF_MOD, HOST,
                                      ratingRange));
        }

        @Test
        void testEnforcedRangeShowsPlayerInRange() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            assertTrue(isVisibleWithRating(PLAYER, 1500));
        }

        @Test
        void testEnforcedRangeHidesPlayerBelowMin() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            assertFalse(isVisibleWithRating(PLAYER, 999));
        }

        @Test
        void testEnforcedRangeHidesPlayerAboveMax() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            assertFalse(isVisibleWithRating(PLAYER, 2001));
        }

        @Test
        void testEnforcedRangeUsesDisplayedRating() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            assertFalse(isVisibleWithRating(PLAYER, new LeaderboardRating(GLOBAL.id(), 1500, 200)));
        }

        @Test
        void testEnforcedRangeTreatsMissingRatingAsZero() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            assertFalse(isVisibleWithoutRating(PLAYER));
        }

        @Test
        void testEnforcedRangeStillHidesFoes() {
            hostLobbyWith(new Visibility.Public(Set.of(PLAYER.id())), ENFORCED_RANGE);

            assertFalse(isVisibleWithRating(PLAYER, 1500));
        }

        @Test
        void testEnforcedRangeStillHidesNonFriends() {
            hostLobbyWith(new Visibility.Private(Set.of()), ENFORCED_RANGE);

            assertFalse(isVisibleWithRating(PLAYER, 1500));
        }

        @Test
        void testEnforcedRangeAlwaysShowsPlayersInGame() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            assertTrue(isVisibleWithRating(HOST, 0));
        }

        @Test
        void testEnforcedRangeWithoutBoundsVisibleToAll() {
            hostLobbyWith(new Visibility.Public(Set.of()), new RatingRange(true, null, null));

            assertTrue(isVisibleWithoutLookingUpRating(PLAYER));
        }

        @Test
        void testUnenforcedRangeVisibleToAll() {
            hostLobbyWith(new Visibility.Public(Set.of()), new RatingRange(false, 1000, 2000));

            assertTrue(isVisibleWithoutLookingUpRating(PLAYER));
        }

        @Test
        void testUnenforcedRangeIgnoredWhenFilteringFoes() {
            hostLobbyWith(new Visibility.Public(Set.of(OTHER.id())), new RatingRange(false, 1000, 2000));

            assertTrue(isVisibleWithRating(PLAYER, 0));
        }

        @Test
        void testLiveGameIgnoresEnforcedRange() {
            hostLobbyWith(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertTrue(isVisibleWithoutLookingUpRating(PLAYER));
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

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
            assertFalse(gameHandler.isJoinable());
            assertEquals(List.of(new GameLifecycleEvent.Launched(GAME_ID, gameDetails(), launchedAt, LAUNCH_STATS)),
                         recordedEvents.ofType(GameLifecycleEvent.class));
            GameInfo gameInfo = lastUpdate().gameInfo();
            assertEquals(GameStatus.PLAYING, gameInfo.state());
            assertEquals(launchedAt.getEpochSecond(), gameInfo.launchedAt());
        }

        @Test
        void testCoopLaunchUsesCoopDetailsAndSettingsValidity() {
            GameLaunchStats coopLaunchStats = new GameLaunchStats(TITLE, new FAFMap.Vault(1, true),
                                                                  GameValidity.COOP_NOT_RANKED, GameVictory.SANDBOX,
                                                                  PLAYER_STATS, Set.of());
            when(gameSettings.computeLaunchStats()).thenReturn(coopLaunchStats);
            hostLobby(coopGameDetails());
            joinLobby(PLAYER);
            Instant launchedAt = scheduledExecutorService.instant();

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertEquals(
                    List.of(new GameLifecycleEvent.Launched(GAME_ID, coopGameDetails(), launchedAt, coopLaunchStats)),
                    recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testPlayerReachingLobbyAfterLaunchIsNotJoined() {
            hostLobby();
            launch(PLAYER);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            verify(gpgEmitter, never()).send(gpgTo(PLAYER, new GPGMessage.JoinGame(HOST.name(), HOST.id())));
            verify(gpgEmitter, never()).send(gpgTo(HOST, connectTo(PLAYER, true)));
            verify(lobbyEmitter).send(OutboundGameMessage.forSession(PLAYER_SESSION_ID,
                                                                     new GameMessage.GameJoinFailed(null,
                                                                                                    "game_not_ready",
                                                                                                    GAME_ID)));
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verify(gameSettings, never()).removePlayer(PLAYER.id());
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
        }

        @Test
        void testRemovedLatePlayerIsNoLongerInGame() {
            hostLobby();
            launch(PLAYER);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.LOBBY));

            assertEquals(GameHandler.RestoreResult.NOT_IN_GAME,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));
            assertFalse(gameHandler.removePlayerSession(PLAYER_SESSION_ID, PLAYER.id()));
        }

        @Test
        void testLaunchingTwiceOnlyLaunchesOnce() {
            startLiveGame();

            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            assertEquals(1, recordedEvents.ofType(GameLifecycleEvent.Launched.class).size());
        }

        @Test
        void testGameSettingIgnoredWhenLive() {
            startLiveGame();

            send(HOST, new GameOption.Title("new title"));

            verify(gameSettings, never()).processGameSetting(any());
        }

        @Test
        void testPlayerLeavingLiveGameKeepsSettings() {
            startLiveGame();

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));
            send(PLAYER, new GPGMessage.GameEnded());

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            verify(gameSettings, never()).removePlayer(PLAYER.id());
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
        }

        @Test
        void testEndedPlayerStaysInLiveGameUntilGameEnded() {
            startLiveGame();

            send(PLAYER, new GPGMessage.GameEnded());

            assertTrue(recordedEvents.ofType(GamePlayerEvent.Left.class).isEmpty());
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(List.of(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())),
                         recordedEvents.ofType(GamePlayerEvent.Left.class));
        }

        @Test
        void testEndedPlayerDoesNotDisconnectPeers() {
            startLiveGame();

            send(PLAYER, new GPGMessage.GameEnded());

            verifyNoDisconnectFromPeer();
        }

        @Test
        void testGameClosesWhenRemainingPlayersEnded() {
            startLiveGame();

            send(HOST, new GPGMessage.GameEnded());
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(1, recordedEvents.ofType(GameLifecycleEvent.Finished.class).size());
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
        }

        @Test
        void testGameClosesWhenAllPlayersEnded() {
            startLiveGame();

            send(HOST, gameState(GPGMessage.GameState.Value.Known.ENDED));
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(1, recordedEvents.ofType(GameLifecycleEvent.Finished.class).size());
        }

        @Test
        void testEndedPlayerDoesNotKeepDisconnectedGameOpen() {
            startLiveGame();

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));
            disconnect(HOST);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD);

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
        }

        @Test
        void testEndedPlayerRemovedWhenSessionDisconnects() {
            startLiveGame();
            send(PLAYER, new GPGMessage.GameEnded());

            disconnect(PLAYER);

            assertEquals(List.of(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())),
                         recordedEvents.ofType(GamePlayerEvent.Left.class));
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
        }

        @Test
        void testEndedPlayerCannotRestore() {
            startLiveGame();
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(GameHandler.RestoreResult.ENDED,
                         gameHandler.updatePlayerSession(PLAYER.id(), NEW_SESSION_ID));

            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));
            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
        }

        @Test
        void testGameContinuesWhileConnectedPlayersRemain() {
            startLiveGame();

            send(HOST, new GPGMessage.GameEnded());
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD.multipliedBy(2));

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Closed.class).isEmpty());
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

            Set<TeamResult> teamResults = Set.of(
                    new TeamResult(Map.of(HOST_HOLDER, new TeamResult.ArmyResult(TeamResult.Outcome.VICTORY, 10))),
                    new TeamResult(Map.of(PLAYER_HOLDER, new TeamResult.ArmyResult(TeamResult.Outcome.DEFEAT, -10))));
            assertTrue(recordedEvents.contains(new GameLifecycleEvent.Finished(GAME_ID, gameDetails(), endedAt,
                                                                               new GameFinishStats(
                                                                                       new GameOutcomeStats.NonCoop(
                                                                                               GameValidity.VALID,
                                                                                               teamResults),
                                                                                       Map.of()))));
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Cancelled.class).isEmpty());
            verify(gameMetrics).recordGameEnd(gameDetails(), GameHandlerState.LIVE);
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(GameStatus.CLOSED, lastUpdate().gameInfo().state());
        }

        @Test
        void testJsonStatsAreInFinishStats() {
            JsonStatsPayload.ArmyStats hostStats = armyStats(HOST.name(), 100);
            JsonStatsPayload.ArmyStats playerStats = armyStats(PLAYER.name(), 100);
            startLiveGame();

            send(HOST, jsonStats(hostStats, playerStats));
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(Map.of(HOST_PLAYER_STATS, hostStats, PLAYER_PLAYER_STATS, playerStats),
                         finishStats().armyStats());
        }

        @Test
        void testLatestJsonStatsAreInFinishStats() {
            JsonStatsPayload.ArmyStats earlier = armyStats(HOST.name(), 100);
            JsonStatsPayload.ArmyStats later = armyStats(HOST.name(), 200);
            startLiveGame();

            send(PLAYER, jsonStats(later));
            send(HOST, jsonStats(earlier));
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(Map.of(HOST_PLAYER_STATS, later), finishStats().armyStats());
        }

        @Test
        void testAiJsonStatsAreInFinishStats() {
            GamePlayerStats aiStats = new GamePlayerStats(new SlotHolder.AI("AI: Rufus"), 1, 3, TEAM_2, 3, 3);
            when(gameSettings.computeLaunchStats()).thenReturn(
                    launchStats(GameValidity.HAS_AI_PLAYERS, Set.of(HOST_PLAYER_STATS, aiStats)));
            JsonStatsPayload.ArmyStats rufusStats = armyStats("AI: Rufus", 100);
            startLiveGame();

            send(HOST, jsonStats(rufusStats));
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(Map.of(aiStats, rufusStats), finishStats().armyStats());
        }

        @Test
        void testJsonStatsOfArmyNotInGameAreIgnored() {
            startLiveGame();

            send(HOST, jsonStats(armyStats(OTHER.name(), 100)));
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(Map.of(), finishStats().armyStats());
        }

        @Test
        void testJsonStatsOfPlayerNotRegisteredAreIgnored() {
            when(gameSettings.computeLaunchStats()).thenReturn(
                    launchStats(GameValidity.VALID, Set.of(HOST_PLAYER_STATS, PLAYER_PLAYER_STATS)));
            when(gameSettings.getRegisteredPlayerMap()).thenReturn(Map.of(HOST.id(), HOST));
            hostLobby();
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            send(HOST, jsonStats(armyStats(HOST.name(), 100), armyStats(PLAYER.name(), 100)));
            send(HOST, new GPGMessage.GameEnded());

            assertEquals(Map.of(HOST_PLAYER_STATS, armyStats(HOST.name(), 100)), finishStats().armyStats());
        }

        /// The registered players outlive their connection once the game is live, so a player who left keeps their
        /// army name.
        @Test
        void testJsonStatsOfPlayerWhoLeftAfterLaunchAreInFinishStats() {
            JsonStatsPayload.ArmyStats playerStats = armyStats(PLAYER.name(), 100);
            startLiveGame();
            send(PLAYER, gameState(GPGMessage.GameState.Value.Known.ENDED));

            send(HOST, jsonStats(playerStats));
            send(HOST, new GPGMessage.GameEnded());

            assertEquals(Map.of(PLAYER_PLAYER_STATS, playerStats), finishStats().armyStats());
            verify(gameSettings, never()).removePlayer(PLAYER.id());
        }

        /// The army name is the name the player was registered with, not a name reported for another army.
        @Test
        void testArmyNamesComeFromRegisteredPlayers() {
            GamePlayer renamed = new GamePlayer(PLAYER.id(), "renamed");
            when(gameSettings.getRegisteredPlayerMap()).thenReturn(Map.of(HOST.id(), HOST, PLAYER.id(), renamed));
            JsonStatsPayload.ArmyStats renamedStats = armyStats("renamed", 100);
            startLiveGame();

            send(HOST, jsonStats(armyStats(PLAYER.name(), 100), renamedStats));
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(Map.of(PLAYER_PLAYER_STATS, renamedStats), finishStats().armyStats());
        }

        @Test
        void testInvalidLaunchValidityIsKeptWhenFinished() {
            when(gameSettings.computeLaunchStats()).thenReturn(launchStats(GameValidity.BAD_MAP, PLAYER_STATS));
            startLiveGame();
            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(HOST, result(PLAYER_ARMY, DEFEAT, -10));
            send(PLAYER, result(HOST_ARMY, VICTORY, 10));
            send(PLAYER, result(PLAYER_ARMY, DEFEAT, -10));

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(GameValidity.BAD_MAP, finishStats().outcomeStats().validity());
        }

        @Test
        void testOperationCompleteDoesNotAffectNonCoopGame() {
            startLiveGame();
            scheduledExecutorService.advance(Duration.ofMinutes(20));

            send(HOST, new GPGMessage.OperationComplete(true, true, COMPLETION_TIME));
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(new GameOutcomeStats.NonCoop(GameValidity.VALID, Set.of(new TeamResult(
                                 Map.of(HOST_HOLDER, new TeamResult.ArmyResult(TeamResult.Outcome.UNKNOWN, 0))), new TeamResult(
                                 Map.of(PLAYER_HOLDER, new TeamResult.ArmyResult(TeamResult.Outcome.UNKNOWN, 0))))),
                         finishStats().outcomeStats());
        }

        @Test
        void testCloseLiveGameWithoutResultsFinishesValid() {
            startLiveGame();
            scheduledExecutorService.advance(Duration.ofMinutes(20));

            gameHandler.closeGame();

            assertEquals(GameValidity.VALID, finishStats().outcomeStats().validity());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Cancelled.class).isEmpty());
        }

        @Test
        void testTooManyDesyncs() {
            startLiveGame();
            scheduledExecutorService.advance(Duration.ofMinutes(20));
            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(HOST, result(PLAYER_ARMY, DEFEAT, -10));
            for (int i = 0; i < 21; i++) {
                send(HOST, new GPGMessage.Desync(i, HOST_ARMY, "a", "b"));
            }

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(GameValidity.TOO_MANY_DESYNCS, finishStats().outcomeStats().validity());
        }

        @Test
        void testDesyncsAtLimitAreAllowed() {
            startLiveGame();
            scheduledExecutorService.advance(Duration.ofMinutes(20));
            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(HOST, result(PLAYER_ARMY, DEFEAT, -10));
            for (int i = 0; i < 20; i++) {
                send(HOST, new GPGMessage.Desync(i, HOST_ARMY, "a", "b"));
            }

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(GameValidity.VALID, finishStats().outcomeStats().validity());
        }

        private void reportHostVictory() {
            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(HOST, result(PLAYER_ARMY, DEFEAT, -10));
        }

        private void endGame() {
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());
        }

        @Test
        void testCustomGameEndedWithinAMinutePerPlayerIsTooShort() {
            startLiveGame();
            scheduledExecutorService.advance(Duration.ofMinutes(2).minusSeconds(1));
            reportHostVictory();

            endGame();

            assertEquals(GameValidity.TOO_SHORT, finishStats().outcomeStats().validity());
        }

        @Test
        void testEnforcedRatingKeepsShortGameValid() {
            startLiveGame();
            send(PLAYER, new GPGMessage.EnforceRating());
            reportHostVictory();

            endGame();

            assertEquals(GameValidity.VALID, finishStats().outcomeStats().validity());
        }

        @Test
        void testShortMatchmakerGameIsNotTooShort() {
            hostLobby(new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL, MATCHMAKER, FAF_MOD, HOST,
                                      NO_RATING_RANGE));
            joinLobby(PLAYER);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));
            reportHostVictory();

            endGame();

            assertEquals(GameValidity.VALID, finishStats().outcomeStats().validity());
        }

        @Test
        void testTeamkillIsRecordedOnceForAllReports() {
            startLiveGame();
            GPGMessage.TeamkillHappened teamkill = new GPGMessage.TeamkillHappened(300, PLAYER.id(),
                                                                                   PLAYER.name(),
                                                                                   HOST.id(),
                                                                                   HOST.name());

            send(HOST, teamkill);
            send(PLAYER, teamkill);

            assertEquals(List.of(new GameTeamkillEvent(GAME_ID, HOST.id(), PLAYER.id(), 300)),
                         recordedEvents.ofType(GameTeamkillEvent.class));
        }

        @Test
        void testTeamkillsAtDifferentTimesAreBothRecorded() {
            startLiveGame();

            send(HOST, new GPGMessage.TeamkillHappened(300, 2, "player", 1, "host"));
            send(HOST, new GPGMessage.TeamkillHappened(400, 2, "player", 1, "host"));

            assertEquals(List.of(new GameTeamkillEvent(GAME_ID, HOST.id(), PLAYER.id(), 300),
                                 new GameTeamkillEvent(GAME_ID, HOST.id(), PLAYER.id(), 400)),
                         recordedEvents.ofType(GameTeamkillEvent.class));
        }

        @ParameterizedTest
        @FieldSource("com.faforever.server.game.instance.GameHandlerTest#IGNORED_TEAMKILLS")
        void testTeamkillNotBetweenPlayersOfTheGameIsIgnored(@SkipInject GPGMessage.TeamkillHappened teamkill) {
            startLiveGame();

            send(HOST, teamkill);

            assertTrue(recordedEvents.ofType(GameTeamkillEvent.class).isEmpty());
        }

        @Test
        void testDesyncIsRecordedOncePerPlayer() {
            startLiveGame();
            scheduledExecutorService.advance(Duration.ofSeconds(90));

            send(HOST, new GPGMessage.Desync(1, HOST_ARMY, "a", "b"));
            send(HOST, new GPGMessage.Desync(2, HOST_ARMY, "a", "b"));
            Instant hostReportedAt = scheduledExecutorService.instant();
            scheduledExecutorService.advance(Duration.ofSeconds(10));
            send(PLAYER, new GPGMessage.Desync(3, PLAYER_ARMY, "a", "b"));

            assertEquals(List.of(new GameDesyncEvent(GAME_ID, HOST.id(), hostReportedAt, 90),
                                 new GameDesyncEvent(GAME_ID, PLAYER.id(), hostReportedAt.plusSeconds(10), 100)),
                         recordedEvents.ofType(GameDesyncEvent.class));
        }

        @Test
        void testDesyncInLobbyIsNotRecorded() {
            hostLobby();
            joinLobby(PLAYER);

            send(HOST, new GPGMessage.Desync(1, HOST_ARMY, "a", "b"));

            assertTrue(recordedEvents.ofType(GameDesyncEvent.class).isEmpty());
        }

        @Test
        void testTeamkillInLobbyIsIgnored() {
            hostLobby();
            joinLobby(PLAYER);

            send(HOST, new GPGMessage.TeamkillHappened(300, 2, "player", 1, "host"));

            assertTrue(recordedEvents.ofType(GameTeamkillEvent.class).isEmpty());
        }
    }

    @Nested
    class CoopGame {

        private void startLiveCoopGame(GameValidity launchValidity) {
            when(gameSettings.computeLaunchStats()).thenReturn(launchStats(launchValidity, PLAYER_STATS));
            hostLobby(coopGameDetails());
            joinLobby(PLAYER);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));
        }

        private void endGame() {
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());
        }

        @Test
        void testCompletedOperationFinishesWithOperationResult() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);
            scheduledExecutorService.advance(Duration.ofMinutes(43));
            Instant endedAt = scheduledExecutorService.instant();

            send(HOST, new GPGMessage.OperationComplete(true, false, COMPLETION_TIME));
            endGame();

            assertTrue(recordedEvents.contains(new GameLifecycleEvent.Finished(GAME_ID, coopGameDetails(), endedAt,
                                                                               new GameFinishStats(
                                                                                       new GameOutcomeStats.Coop(
                                                                                               GameValidity.COOP_NOT_RANKED,
                                                                                               MAP_FOLDER_NAME,
                                                                                               PLAYER_STATS.size(),
                                                                                               new GameOperationResult(
                                                                                                       true, false,
                                                                                                       COMPLETION_TIME)),
                                                                                       Map.of()))));
            verify(gameMetrics).recordGameEnd(coopGameDetails(), GameHandlerState.LIVE);
        }

        @Test
        void testOperationReportedByAnyPlayerIsUsed() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);

            send(PLAYER, new GPGMessage.OperationComplete(true, true, COMPLETION_TIME));
            endGame();

            assertEquals(new GameOperationResult(true, true, COMPLETION_TIME),
                         ((GameOutcomeStats.Coop) finishStats().outcomeStats()).operationResult());
        }

        @Test
        void testWithoutOperationCompleteFinishesWithoutResultAfterTimeout() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);
            endGame();

            scheduledExecutorService.advance(OPERATION_COMPLETE_TIMEOUT.minusSeconds(1));
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Finished.class).isEmpty());

            scheduledExecutorService.advance(Duration.ofSeconds(1));
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(
                    new GameOutcomeStats.Coop(GameValidity.COOP_NOT_RANKED, MAP_FOLDER_NAME, PLAYER_STATS.size(), null),
                    finishStats().outcomeStats());
        }

        @Test
        void testClosedLiveGameFinishesWithoutResult() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);

            gameHandler.closeGame();

            assertEquals(new GameOutcomeStats.Coop(GameValidity.COOP_NOT_RANKED, MAP_FOLDER_NAME, PLAYER_STATS.size(),
                                                   null), finishStats().outcomeStats());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Cancelled.class).isEmpty());
        }

        @Test
        void testInvalidLaunchValidityIsKept() {
            startLiveCoopGame(GameValidity.WRONG_DIFFICULTY);

            send(HOST, new GPGMessage.OperationComplete(true, false, COMPLETION_TIME));
            endGame();

            assertEquals(GameValidity.WRONG_DIFFICULTY, finishStats().outcomeStats().validity());
        }

        @Test
        void testTooManyDesyncs() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);
            send(HOST, new GPGMessage.OperationComplete(true, false, COMPLETION_TIME));
            for (int i = 0; i <= GameResults.MAX_DESYNCS; i++) {
                send(HOST, new GPGMessage.Desync(i, HOST_ARMY, "a", "b"));
            }

            endGame();

            assertEquals(GameValidity.TOO_MANY_DESYNCS, finishStats().outcomeStats().validity());
        }

        @Test
        void testGameResultsDoNotMakeCoopGameNonCoop() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);
            send(HOST, new GPGMessage.OperationComplete(true, false, COMPLETION_TIME));
            send(HOST, result(HOST_ARMY, VICTORY, 10));

            endGame();

            assertInstanceOf(GameOutcomeStats.Coop.class, finishStats().outcomeStats());
        }

        @Test
        void testJsonStatsAreInFinishStats() {
            JsonStatsPayload.ArmyStats hostStats = armyStats(HOST.name(), 100);
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);

            send(HOST, jsonStats(hostStats));
            endGame();
            send(HOST, new GPGMessage.OperationComplete(true, false, COMPLETION_TIME));

            assertEquals(Map.of(HOST_PLAYER_STATS, hostStats), finishStats().armyStats());
        }

        @Test
        void testOperationCompleteAfterGameEndedFinishesWithOperationResult() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);
            endGame();
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
            assertTrue(recordedEvents.ofType(GameLifecycleEvent.Finished.class).isEmpty());

            send(PLAYER, new GPGMessage.OperationComplete(true, true, COMPLETION_TIME));

            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(new GameOperationResult(true, true, COMPLETION_TIME),
                         ((GameOutcomeStats.Coop) finishStats().outcomeStats()).operationResult());
        }

        @Test
        void testEndedPlayersStayInGameUntilOperationComplete() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);

            endGame();

            assertTrue(recordedEvents.ofType(GamePlayerEvent.Left.class).isEmpty());
            verifyNoDisconnectFromPeer();

            send(HOST, new GPGMessage.OperationComplete(true, false, COMPLETION_TIME));

            assertEquals(Set.of(new GamePlayerEvent.Left(GAME_ID, HOST.id()),
                                new GamePlayerEvent.Left(GAME_ID, PLAYER.id())),
                         Set.copyOf(recordedEvents.ofType(GamePlayerEvent.Left.class)));
        }

        @Test
        void testOperationCompleteWhilePlayersRemainDoesNotFinishGame() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);
            send(HOST, new GPGMessage.GameEnded());

            send(HOST, new GPGMessage.OperationComplete(true, false, COMPLETION_TIME));

            assertEquals(GameHandlerState.LIVE, gameHandler.getState());
            send(PLAYER, new GPGMessage.GameEnded());
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
        }

        @Test
        void testTimeoutOnlyStartsOnceAllPlayersEnded() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);
            send(HOST, new GPGMessage.GameEnded());

            scheduledExecutorService.advance(OPERATION_COMPLETE_TIMEOUT.multipliedBy(2));
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());

            send(PLAYER, new GPGMessage.GameEnded());
            scheduledExecutorService.advance(OPERATION_COMPLETE_TIMEOUT);
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
        }

        @Test
        void testGameFinishesWithoutWaitingOnceNoPlayerIsLeft() {
            startLiveCoopGame(GameValidity.COOP_NOT_RANKED);
            endGame();

            disconnect(HOST);
            assertEquals(GameHandlerState.LIVE, gameHandler.getState());

            disconnect(PLAYER);
            assertEquals(GameHandlerState.ENDED, gameHandler.getState());
            assertEquals(
                    new GameOutcomeStats.Coop(GameValidity.COOP_NOT_RANKED, MAP_FOLDER_NAME, PLAYER_STATS.size(), null),
                    finishStats().outcomeStats());
        }
    }

    @Nested
    class ServiceRequestSettings {

        @Test
        void testGameOptionsAreAppliedInOrder() {
            initialize(serviceGameDetails(), new GameSetup.AdditionalDetails.GameOptions(
                    List.of(new GameOption.Slots(2), new GameOption.Share(GameOption.Share.Known.SHARE_UNTIL_DEATH),
                            new GameOption.Other("Timeouts", new OptionValue.Str("3")))));

            InOrder inOrder = inOrder(gameSettings);
            inOrder.verify(gameSettings).processGameSetting(new GameOption.Slots(2));
            inOrder.verify(gameSettings).processGameSetting(
                    new GameOption.Share(GameOption.Share.Known.SHARE_UNTIL_DEATH));
            inOrder.verify(gameSettings).processGameSetting(
                    new GameOption.Other("Timeouts", new OptionValue.Str("3")));
        }

        @Test
        void testSettingsAreRecorded() {
            initialize(serviceGameDetails(), new GameSetup.AdditionalDetails.GameOptions(
                    List.of(new GameOption.Share(GameOption.Share.Known.SHARE_UNTIL_DEATH))));

            assertFalse(recordedEvents.ofType(GameSnapshotEvent.class).isEmpty());
        }
    }

    @Nested
    class Snapshots {

        private GameSnapshot lastSaved() {
            List<GameSnapshotEvent> snapshots = recordedEvents.ofType(GameSnapshotEvent.class);
            assertFalse(snapshots.isEmpty(), "No snapshot fired");
            return snapshots.getLast().snapshot();
        }

        private GameSnapshot.Player recorded(GamePlayer player) {
            return lastSaved().players()
                              .stream()
                              .filter(recordedPlayer -> recordedPlayer.player().equals(player))
                              .findFirst()
                              .orElseThrow(() -> new AssertionError(player + " not recorded"));
        }

        private static GameSnapshot snapshot(GameHandlerState state, List<GameSnapshot.Player> players,
                                             GameSnapshot.Results results) {
            return new GameSnapshot(GAME_ID, state, HOSTED_AT, state == GameHandlerState.LIVE ? LAUNCHED_AT : null,
                                    GameSnapshot.Details.of(gameDetails()), players, SETTINGS_SNAPSHOT, results,
                                    List.of());
        }

        private static GameSnapshot.Player joined(GamePlayer player) {
            return new GameSnapshot.Player(player, sessionId(player), PlayerConnectionStage.JOINED);
        }

        private static GameSnapshot lobbySnapshot() {
            return snapshot(GameHandlerState.LOBBY, List.of(joined(HOST), joined(PLAYER)), NO_RESULTS);
        }

        private void restore(GameSnapshot snapshot) {
            restore(gameDetails(), snapshot);
        }

        private void restore(GameDetails gameDetails, GameSnapshot snapshot) {
            initialize(gameDetails, new GameSetup.AdditionalDetails.Snapshot(snapshot));
        }

        private boolean closed() {
            return gameHandler.getState() == GameHandlerState.ENDED;
        }

        @Test
        void testStartedPlayerIsRecorded() {
            initialize();
            launch(HOST);

            GameSnapshot snapshot = lastSaved();
            assertEquals(GAME_ID, snapshot.gameId());
            assertEquals(GameHandlerState.INITIALIZING, snapshot.state());
            assertEquals(GameSnapshot.Details.of(gameDetails()), snapshot.details());
            assertEquals(List.of(new GameSnapshot.Player(HOST, HOST_SESSION_ID, PlayerConnectionStage.LAUNCHING)),
                         snapshot.players());
            assertEquals(SETTINGS_SNAPSHOT, snapshot.settings());
        }

        @Test
        void testHostedLobbyIsRecorded() {
            hostLobby();

            GameSnapshot snapshot = lastSaved();
            assertEquals(GameHandlerState.LOBBY, snapshot.state());
            assertEquals(joined(HOST), recorded(HOST));
        }

        @Test
        void testJoinedPlayerIsRecorded() {
            hostLobby();
            joinLobby(PLAYER);

            assertEquals(joined(PLAYER), recorded(PLAYER));
        }

        @Test
        void testGameSettingIsRecorded() {
            hostLobby();
            int snapshotsBefore = recordedEvents.ofType(GameSnapshotEvent.class).size();

            send(HOST, new GameOption.Title("new title"));

            verify(gameSettings).processGameSetting(new GameOption.Title("new title"));
            assertTrue(recordedEvents.ofType(GameSnapshotEvent.class).size() > snapshotsBefore);
        }

        @ParameterizedTest
        @FieldSource("com.faforever.server.game.instance.GameHandlerTest#COOP_OPTIONS")
        void testCoopGameOptionIsRecorded(@SkipInject GameOption<?> option) {
            hostLobby(coopGameDetails());
            int snapshotsBefore = recordedEvents.ofType(GameSnapshotEvent.class).size();

            send(HOST, option);

            verify(gameSettings).processGameSetting(option);
            assertTrue(recordedEvents.ofType(GameSnapshotEvent.class).size() > snapshotsBefore);
        }

        @Test
        void testCoopGameIsRecordedAsCoop() {
            hostLobby(coopGameDetails());

            GameSnapshot.Details details = lastSaved().details();
            assertEquals(GameSnapshot.Details.of(coopGameDetails()), details);
            assertEquals(coopGameDetails(), details.toGameDetails());
        }

        @Test
        void testLaunchIsRecorded() {
            startLiveGame();

            GameSnapshot snapshot = lastSaved();
            assertEquals(GameHandlerState.LIVE, snapshot.state());
            assertNotNull(snapshot.launchedAt());
        }

        @Test
        void testPeerConnectionsAreRecorded() {
            hostLobby();
            joinLobby(PLAYER);

            establishPeer(HOST, PLAYER);

            assertEquals(List.of(new GameSnapshot.PeerConnections(HOST.id(), Set.of(PLAYER.id()))),
                         lastSaved().peerConnections());

            send(HOST, new GPGMessage.DisconnectedPeer(String.valueOf(PLAYER.id())));

            assertEquals(List.of(), lastSaved().peerConnections());
        }

        @Test
        void testRestoredServiceGameGetsFullLaunchTimeoutWithRestoredPeerConnections() {
            GameSnapshot snapshot = new GameSnapshot(GAME_ID, GameHandlerState.LOBBY, HOSTED_AT, null,
                                                     GameSnapshot.Details.of(serviceGameDetails()),
                                                     List.of(joined(HOST), joined(PLAYER)), SETTINGS_SNAPSHOT,
                                                     NO_RESULTS,
                                                     List.of(new GameSnapshot.PeerConnections(HOST.id(),
                                                                                              Set.of(PLAYER.id()))));
            restore(serviceGameDetails(), snapshot);
            gameHandler.refreshPlayerSession(HOST.id(), HOST_SESSION_ID);

            scheduledExecutorService.advance(LAUNCH_TIMEOUT.minusSeconds(1));
            assertFalse(closed());

            scheduledExecutorService.advance(Duration.ofSeconds(1));

            assertEquals(List.of(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of(PLAYER.id()))),
                         recordedEvents.ofType(GameLifecycleEvent.class));
        }

        @Test
        void testResultsAndDesyncsAreRecorded() {
            startLiveGame();

            send(HOST, result(HOST_ARMY, VICTORY, 10));
            send(PLAYER, new GPGMessage.Desync(1, PLAYER_ARMY, "a", "b"));

            GameSnapshot.Results results = lastSaved().results();
            assertEquals(1, results.desyncs());
            assertEquals(Set.of(PLAYER.id()), results.desyncReporters());
            assertEquals(List.of(new GameSnapshot.ReportedResult(HOST_ARMY, HOST.id(), "VICTORY", 10, List.of())),
                         results.reportedResults());
        }

        @Test
        void testJsonStatsAreRecorded() {
            JsonStatsPayload.ArmyStats hostStats = armyStats(HOST.name(), 100);
            startLiveGame();

            send(PLAYER, jsonStats(hostStats));

            assertEquals(List.of(new GameSnapshot.ReportedStats(HOST.name(), PLAYER.id(), hostStats)),
                         lastSaved().results().reportedStats());
        }

        @Test
        void testOperationCompleteIsRecorded() {
            when(gameSettings.computeLaunchStats()).thenReturn(launchStats(GameValidity.COOP_NOT_RANKED, PLAYER_STATS));
            hostLobby(coopGameDetails());
            joinLobby(PLAYER);
            send(HOST, gameState(GPGMessage.GameState.Value.Known.LAUNCHING));

            send(HOST, new GPGMessage.OperationComplete(true, false, COMPLETION_TIME));

            assertEquals(List.of(new GameSnapshot.ReportedOperation(HOST.id(), new GameOperationResult(true, false,
                                                                                                       COMPLETION_TIME))),
                         lastSaved().results().reportedOperations());
        }

        @Test
        void testRestoredSessionIsRecorded() {
            hostLobby();

            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(HOST.id(), NEW_SESSION_ID));

            assertEquals(NEW_SESSION_ID, recorded(HOST).sessionId());
        }

        /// The recorder deletes the game's snapshot when the closed event fires; a snapshot fired after it would record
        /// the game again.
        @Test
        void testClosedGameFiresNoSnapshot() {
            hostLobby();
            int snapshotsBefore = recordedEvents.ofType(GameSnapshotEvent.class).size();

            gameHandler.closeGame();

            assertEquals(snapshotsBefore, recordedEvents.ofType(GameSnapshotEvent.class).size());
            assertTrue(recordedEvents.contains(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())));
        }

        @Test
        void testRestoreLobby() {
            GameSnapshot snapshot = lobbySnapshot();

            restore(snapshot);

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
            assertTrue(gameHandler.isJoinable());
            assertTrue(isVisibleWithoutRating(OTHER));
            assertEquals(GameStatus.OPEN, lastUpdate().gameInfo().state());
            verify(gameSettings).restore(SETTINGS_SNAPSHOT);
            assertEquals(snapshot, lastSaved());
        }

        @Test
        void testRestoreCoopLobby() {
            GameSnapshot.Settings coopSettings = new GameSnapshot.Settings(TITLE, MAP_FOLDER_NAME, NUM_SLOTS,
                                                                           List.of(new GameOption.Victory(
                                                                                           GameOption.Victory.Known.SANDBOX),
                                                                                   new GameOption.TeamSpawn(
                                                                                           GameOption.TeamSpawn.Known.FIXED),
                                                                                   new GameOption.RevealCivilians(
                                                                                           GameOption.TrueFalse.FALSE),
                                                                                   new GameOption.Difficulty(
                                                                                           GameOption.Difficulty.Known.HARD),
                                                                                   new GameOption.Expansion(
                                                                                           GameOption.TrueFalse.TRUE)),
                                                                           List.of(), List.of(), List.of());
            when(gameSettings.snapshot()).thenReturn(coopSettings);
            GameSnapshot snapshot = new GameSnapshot(GAME_ID, GameHandlerState.LOBBY, HOSTED_AT, null,
                                                     GameSnapshot.Details.of(coopGameDetails()),
                                                     List.of(joined(HOST), joined(PLAYER)), coopSettings, NO_RESULTS,
                                                     List.of());
            restore(coopGameDetails(), snapshot);

            assertEquals(GameHandlerState.LOBBY, gameHandler.getState());
            assertTrue(gameHandler.isJoinable());
            assertEquals(GameType.PlayerControlled.COOP, lastUpdate().gameInfo().gameType());
            verify(gameSettings).restore(coopSettings);
            assertEquals(snapshot, lastSaved());
        }

        @Test
        void testRestoredLobbyJoinsNewPlayersToRestoredPlayers() {
            restore(lobbySnapshot());

            joinLobby(OTHER);

            List<GPGMessage.Server> messages = gpgMessagesTo(OTHER);
            assertTrue(messages.contains(new GPGMessage.JoinGame(HOST.name(), HOST.id())));
            assertTrue(messages.contains(connectTo(PLAYER, true)));
            assertTrue(gpgMessagesTo(HOST).contains(connectTo(OTHER, true)));
            assertTrue(gpgMessagesTo(PLAYER).contains(connectTo(OTHER, false)));
        }

        @Test
        void testRestoredGameWithoutConfirmedSessionsCloses() {
            restore(lobbySnapshot());

            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD);

            assertTrue(closed());
            assertTrue(recordedEvents.contains(new GameLifecycleEvent.Cancelled(GAME_ID, Set.of())));
        }

        @Test
        void testConfirmedSessionKeepsRestoredGameOpen() {
            restore(lobbySnapshot());

            gameHandler.refreshPlayerSession(HOST.id(), HOST_SESSION_ID);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD);

            assertFalse(closed());
        }

        @Test
        void testRestoredLobbyPlayerNotReconnectingIsRemoved() {
            restore(lobbySnapshot());
            gameHandler.refreshPlayerSession(HOST.id(), HOST_SESSION_ID);

            scheduledExecutorService.advance(LOBBY_RECONNECT_TIMEOUT);

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
            assertFalse(closed());
        }

        @Test
        void testRestoredLobbyPlayerReconnectingIsKept() {
            restore(lobbySnapshot());
            gameHandler.refreshPlayerSession(HOST.id(), HOST_SESSION_ID);
            gameHandler.refreshPlayerSession(PLAYER.id(), PLAYER_SESSION_ID);

            scheduledExecutorService.advance(LOBBY_RECONNECT_TIMEOUT);

            assertFalse(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, PLAYER.id())));
        }

        @Test
        void testConfirmingAnotherSessionDoesNotReconnect() {
            restore(lobbySnapshot());

            gameHandler.refreshPlayerSession(HOST.id(), OTHER_SESSION_ID);
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD);

            assertTrue(closed());
        }

        @Test
        void testRestoredSessionKeepsRestoredGameOpen() {
            restore(lobbySnapshot());

            assertEquals(GameHandler.RestoreResult.RESTORED,
                         gameHandler.updatePlayerSession(HOST.id(), NEW_SESSION_ID));
            scheduledExecutorService.advance(DISCONNECT_GRACE_PERIOD);

            assertFalse(closed());
        }

        @Test
        void testEndedPlayerIsRecorded() {
            startLiveGame();

            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(new GameSnapshot.Player(PLAYER, PLAYER_SESSION_ID, PlayerConnectionStage.ENDED),
                         recorded(PLAYER));
        }

        @Test
        void testRestoredGameOfEndedPlayersCloses() {
            restore(snapshot(GameHandlerState.LIVE,
                             List.of(new GameSnapshot.Player(HOST, HOST_SESSION_ID, PlayerConnectionStage.ENDED),
                                     new GameSnapshot.Player(PLAYER, PLAYER_SESSION_ID, PlayerConnectionStage.ENDED)),
                             NO_RESULTS));

            assertTrue(closed());
        }

        @Test
        void testRestoredLiveGameFinishesWithRestoredResults() {
            List<GameSnapshot.ReportedResult> reportedResults = List.of(
                    new GameSnapshot.ReportedResult(HOST_ARMY, HOST.id(), "VICTORY", 10, List.of()),
                    new GameSnapshot.ReportedResult(PLAYER_ARMY, HOST.id(), "DEFEAT", -10, List.of()));
            List<GameSnapshot.ReportedStats> reportedStats = List.of();
            GameSnapshot.Results results = new GameSnapshot.Results(0, Set.of(), List.of(), reportedResults,
                                                                    reportedStats,
                                                                    false);
            restore(snapshot(GameHandlerState.LIVE, List.of(joined(HOST), joined(PLAYER)), results));
            assertTrue(isVisibleWithoutLookingUpRating(OTHER));
            gameHandler.refreshPlayerSession(HOST.id(), HOST_SESSION_ID);
            gameHandler.refreshPlayerSession(PLAYER.id(), PLAYER_SESSION_ID);
            scheduledExecutorService.advanceTo(LAUNCHED_AT.plus(Duration.ofMinutes(20)));

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(GameValidity.VALID, finishStats().outcomeStats().validity());
            assertEquals(HOSTED_AT, lastUpdate().gameInfo().hostedAt());
        }

        @Test
        void testEnforcedRatingIsRecorded() {
            startLiveGame();
            assertFalse(lastSaved().results().ratingEnforced());

            send(PLAYER, new GPGMessage.EnforceRating());

            assertTrue(lastSaved().results().ratingEnforced());
        }

        @Test
        void testRestoredLiveGameFinishesWithRestoredJsonStats() {
            JsonStatsPayload.ArmyStats hostStats = armyStats(HOST.name(), 100);
            JsonStatsPayload.ArmyStats playerStats = armyStats(PLAYER.name(), 100);
            GameSnapshot.Results results = new GameSnapshot.Results(0, Set.of(), List.of(), List.of(),
                                                                    List.of(new GameSnapshot.ReportedStats(HOST.name(),
                                                                                                           HOST.id(),
                                                                                                           hostStats),
                                                                            new GameSnapshot.ReportedStats(
                                                                                    PLAYER.name(), HOST.id(),
                                                                                    playerStats)), false);
            restore(snapshot(GameHandlerState.LIVE, List.of(joined(HOST), joined(PLAYER)), results));

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(Map.of(HOST_PLAYER_STATS, hostStats, PLAYER_PLAYER_STATS, playerStats),
                         finishStats().armyStats());
        }

        @Test
        void testRestoredLiveGameMatchesJsonStatsReportedAfterRestore() {
            JsonStatsPayload.ArmyStats hostStats = armyStats(HOST.name(), 100);
            restore(snapshot(GameHandlerState.LIVE, List.of(joined(HOST), joined(PLAYER)), NO_RESULTS));
            gameHandler.refreshPlayerSession(HOST.id(), HOST_SESSION_ID);
            gameHandler.refreshPlayerSession(PLAYER.id(), PLAYER_SESSION_ID);

            send(HOST, jsonStats(hostStats));
            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(Map.of(HOST_PLAYER_STATS, hostStats), finishStats().armyStats());
        }

        @Test
        void testRestoredCoopGameFinishesWithRestoredOperation() {
            when(gameSettings.computeLaunchStats()).thenReturn(launchStats(GameValidity.COOP_NOT_RANKED, PLAYER_STATS));
            GameOperationResult operationResult = new GameOperationResult(true, true, COMPLETION_TIME);
            GameSnapshot.Results results = new GameSnapshot.Results(0, Set.of(),
                                                                    List.of(new GameSnapshot.ReportedOperation(
                    HOST.id(), operationResult)), List.of(), List.of(), false);
            GameSnapshot snapshot = new GameSnapshot(GAME_ID, GameHandlerState.LIVE, HOSTED_AT, LAUNCHED_AT,
                                                     GameSnapshot.Details.of(coopGameDetails()),
                                                     List.of(joined(HOST), joined(PLAYER)), SETTINGS_SNAPSHOT, results,
                                                     List.of());
            restore(coopGameDetails(), snapshot);

            send(HOST, new GPGMessage.GameEnded());
            send(PLAYER, new GPGMessage.GameEnded());

            assertEquals(new GameOutcomeStats.Coop(GameValidity.COOP_NOT_RANKED, MAP_FOLDER_NAME, PLAYER_STATS.size(),
                                                   operationResult), finishStats().outcomeStats());
        }

        @Test
        void testRestoredEndedCoopGameAwaitsOperationComplete() {
            GameSnapshot snapshot = new GameSnapshot(GAME_ID, GameHandlerState.LIVE, HOSTED_AT, LAUNCHED_AT,
                                                     GameSnapshot.Details.of(coopGameDetails()),
                                                     List.of(new GameSnapshot.Player(HOST, HOST_SESSION_ID,
                                                                                     PlayerConnectionStage.ENDED)),
                                                     SETTINGS_SNAPSHOT, NO_RESULTS, List.of());
            restore(coopGameDetails(), snapshot);
            assertFalse(closed());

            scheduledExecutorService.advance(OPERATION_COMPLETE_TIMEOUT);

            assertTrue(closed());
        }

        @Test
        void testRestoredLaunchingPlayerTimesOut() {
            restore(snapshot(GameHandlerState.INITIALIZING,
                             List.of(new GameSnapshot.Player(HOST, HOST_SESSION_ID, PlayerConnectionStage.LAUNCHING)),
                             NO_RESULTS));
            gameHandler.refreshPlayerSession(HOST.id(), HOST_SESSION_ID);

            scheduledExecutorService.advance(PLAYER_TIMEOUT);

            assertTrue(recordedEvents.contains(new GamePlayerEvent.Left(GAME_ID, HOST.id())));
            assertTrue(closed());
        }
    }

    @Singleton
    static class RecordedEvents {

        private final List<GameEvent> events = new ArrayList<>();

        void onGameEvent(@Observes GameEvent event) {
            events.add(event);
        }

        List<GameEvent> all() {
            return List.copyOf(events);
        }

        boolean contains(GameEvent event) {
            return events.contains(event);
        }

        <T> List<T> ofType(Class<T> type) {
            return events.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }

    static class ExecutorProducer {
        @Produces
        @Dependent
        GameSetup gameSetup() {
            return Objects.requireNonNull(gameSetup, "Call initialize before using the game handler");
        }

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
