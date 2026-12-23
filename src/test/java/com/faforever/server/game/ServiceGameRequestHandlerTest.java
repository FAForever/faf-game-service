package com.faforever.server.game;

import com.faforever.server.game.PlayerGameState.StartId;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.service.PlayerLockRequest;
import com.faforever.server.message.service.PlayerLockResponse;
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.message.service.ServiceGameResponse;
import com.faforever.server.testutil.CallerThreadExecutorService;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import io.smallrye.reactive.messaging.rabbitmq.IncomingRabbitMQMetadata;
import io.smallrye.reactive.messaging.rabbitmq.OutgoingRabbitMQMetadata;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Metadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
class ServiceGameRequestHandlerTest {

    private static final int GAME_ID = 101;
    private static final long HOST_SESSION_ID = 10;
    private static final long PLAYER_SESSION_ID = 20;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final GamePlayer PLAYER = new GamePlayer(2, "player");
    private static final String TITLE = "title";
    private static final String MAP_NAME = "scmp_007";
    private static final Duration LOCK_DURATION = Duration.ofSeconds(30);
    private static final GameType.ServiceControlled MATCHMAKER = new GameType.ServiceControlled("matchmaker");
    private static final Leaderboard GLOBAL = new Leaderboard(2, "global");
    private static final FeaturedMod FAF_MOD = new FeaturedMod(6, "faf");
    private static final Map<String, String> GAME_OPTIONS = Map.of("Share", "ShareUntilDeath");
    private static final String LOCK_REQUEST_ID = "lock-request";
    private static final String SERVICE_REQUEST_ID = "service-request";
    private static final StartId SERVICE_LAUNCH_ID = new StartId.Service(SERVICE_REQUEST_ID);

    @Inject
    ServiceGameRequestHandler serviceGameRequestHandler;

    @InjectMock
    GameRegistry gameRegistry;
    @InjectMock
    PlayerGameStateRegistry playerGameStates;
    @InjectMock
    GameObjectRepository gameObjectRepository;

    private static String routingKey(Message<?> message) {
        return message.getMetadata(OutgoingRabbitMQMetadata.class).orElseThrow().getRoutingKey();
    }

    private static PlayerLockRequest acquireLockRequest() {
        return new PlayerLockRequest(LOCK_REQUEST_ID, PLAYER.id(), MATCHMAKER,
                                     new PlayerLockRequest.Action.Acquire(LOCK_DURATION));
    }

    @Nested
    class PlayerLocks {

        private Message<PlayerLockResponse> acquireLock() {
            return serviceGameRequestHandler.handlePlayerLockRequest(Message.of(acquireLockRequest()));
        }

        private static void assertAccepted(Message<PlayerLockResponse> response) {
            assertEquals(new PlayerLockResponse(LOCK_REQUEST_ID, new PlayerLockResponse.State.Accepted()),
                         response.getPayload());
            assertEquals("player.lock.accepted", routingKey(response));
        }

        @Test
        void testAcquireLockAccepted() {
            when(playerGameStates.tryLock(PLAYER.id(), MATCHMAKER, LOCK_DURATION)).thenReturn(true);

            assertAccepted(acquireLock());
        }

        @Test
        void testAcquireLockRejected() {
            when(playerGameStates.tryLock(PLAYER.id(), MATCHMAKER, LOCK_DURATION)).thenReturn(false);

            Message<PlayerLockResponse> response = acquireLock();

            assertEquals(new PlayerLockResponse(LOCK_REQUEST_ID, new PlayerLockResponse.State.Rejected()),
                         response.getPayload());
            assertEquals("player.lock.rejected", routingKey(response));
        }

        @Test
        void testReleaseLock() {
            Message<PlayerLockResponse> response = serviceGameRequestHandler.handlePlayerLockRequest(Message.of(
                    new PlayerLockRequest(LOCK_REQUEST_ID, PLAYER.id(), MATCHMAKER,
                                          new PlayerLockRequest.Action.Release())));

            assertAccepted(response);
            verify(playerGameStates).releaseLock(PLAYER.id(), MATCHMAKER);
        }
    }

    @Nested
    class ReplyRouting {

        private static final String REPLY_TO = "reply-queue";

        private static <T> Message<T> withReplyTo(T payload) {
            IncomingRabbitMQMetadata incomingMetadata = Mockito.mock(IncomingRabbitMQMetadata.class);
            when(incomingMetadata.getReplyTo()).thenReturn(REPLY_TO);
            return Message.of(payload, Metadata.of(incomingMetadata));
        }

        private static void assertRepliedDirectly(Message<?> response) {
            OutgoingRabbitMQMetadata metadata = response.getMetadata(OutgoingRabbitMQMetadata.class).orElseThrow();
            assertEquals(REPLY_TO, metadata.getRoutingKey());
            assertEquals(Optional.of(""), metadata.getExchange());
        }

        @Test
        void testLockResponseSentToReplyQueue() {
            when(playerGameStates.tryLock(PLAYER.id(), MATCHMAKER, LOCK_DURATION)).thenReturn(true);

            assertRepliedDirectly(serviceGameRequestHandler.handlePlayerLockRequest(withReplyTo(acquireLockRequest())));
        }

        @Test
        void testLaunchResponseSentToReplyQueue() {
            ServiceGameRequest request = new ServiceGameRequest(SERVICE_REQUEST_ID, TITLE, MAP_NAME, MATCHMAKER,
                                                                GAME_OPTIONS, GLOBAL.id(), FAF_MOD.id(), HOST.id(),
                                                                List.of());

            assertRepliedDirectly(serviceGameRequestHandler.handleServiceLaunchRequest(withReplyTo(request)));
        }
    }

    @Nested
    class ServiceLaunch {

        private final GameHandler gameHandler = Mockito.mock(GameHandler.class);

        @BeforeEach
        void setUp() {
            when(gameObjectRepository.loadLeaderboard(GLOBAL.id())).thenReturn(GLOBAL);
            when(gameObjectRepository.loadFeaturedMod(FAF_MOD.id())).thenReturn(FAF_MOD);
            when(gameObjectRepository.loadPlayer(HOST.id())).thenReturn(HOST);
            when(gameObjectRepository.loadPlayer(PLAYER.id())).thenReturn(PLAYER);
            when(playerGameStates.tryPrepareStart(anyInt(), any(), any())).thenReturn(true);
            when(gameRegistry.create(any(), any(), any())).thenReturn(gameHandler);
            when(gameHandler.getGameId()).thenReturn(GAME_ID);
            when(playerGameStates.start(any(), any(), any())).thenReturn(true);
        }

        private static long sessionId(GamePlayer player) {
            return player.equals(HOST) ? HOST_SESSION_ID : PLAYER_SESSION_ID;
        }

        private static ServiceGameRequest serviceGameRequest(GamePlayer... players) {
            List<ServiceGameRequest.LaunchParameters> launchParameters = new ArrayList<>();
            for (int i = 0; i < players.length; i++) {
                launchParameters.add(new ServiceGameRequest.LaunchParameters(sessionId(players[i]), players[i].id(),
                                                                             i + 1, i + 2, Faction.UEF));
            }
            return new ServiceGameRequest(SERVICE_REQUEST_ID, TITLE, MAP_NAME, MATCHMAKER, GAME_OPTIONS, GLOBAL.id(),
                                          FAF_MOD.id(), players[0].id(), launchParameters);
        }

        private static PlayerLaunchDetails automaticLaunchDetails(GamePlayer player, int index) {
            return new PlayerLaunchDetails.Automatic(sessionId(player), player, GAME_OPTIONS, index + 1, 2, index + 2,
                                                     Faction.UEF);
        }

        private static GameDetails serviceGameDetails() {
            return new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL, MATCHMAKER, FAF_MOD, HOST,
                                   new RatingRange(false, null, null));
        }

        private Message<ServiceGameResponse> launch(ServiceGameRequest request) {
            return serviceGameRequestHandler.handleServiceLaunchRequest(Message.of(request));
        }

        /// Asserts the request was rejected without creating a game, and that each player's lock for the game type and
        /// launching state for the request were cleared.
        private void assertRejected(Message<ServiceGameResponse> response, GamePlayer... players) {
            assertEquals(new ServiceGameResponse(SERVICE_REQUEST_ID, new ServiceGameResponse.State.Rejected()),
                         response.getPayload());
            assertEquals("game.launch.rejected", routingKey(response));
            verify(gameRegistry, never()).create(any(), any(), any());
            for (GamePlayer player : players) {
                verify(playerGameStates).releaseLock(player.id(), MATCHMAKER);
                verify(playerGameStates).cancelStart(player.id(), SERVICE_LAUNCH_ID);
            }
        }

        /// Asserts the request was rejected while validating it, before any player started launching.
        private void assertRejectedBeforeLaunching(Message<ServiceGameResponse> response, GamePlayer... players) {
            assertRejected(response, players);
            verify(playerGameStates, never()).tryPrepareStart(anyInt(), any(), any());
        }

        @Test
        void testLaunchAccepted() {
            Message<ServiceGameResponse> response = launch(serviceGameRequest(HOST, PLAYER));

            assertEquals(new ServiceGameResponse(SERVICE_REQUEST_ID, new ServiceGameResponse.State.Accepted(GAME_ID)),
                         response.getPayload());
            assertEquals("game.launch.accepted", routingKey(response));
            verify(playerGameStates).tryPrepareStart(HOST.id(), MATCHMAKER, SERVICE_LAUNCH_ID);
            verify(playerGameStates).tryPrepareStart(PLAYER.id(), MATCHMAKER, SERVICE_LAUNCH_ID);
            verify(gameRegistry).create(TITLE, MAP_NAME, serviceGameDetails());
        }

        @Test
        void testLaunchInitializesSettingsFromRequest() {
            ServiceGameRequest request = serviceGameRequest(HOST, PLAYER);

            launch(request);

            verify(gameHandler).initializeServiceRequestSettings(GAME_OPTIONS, request.playerLaunchParameters());
        }

        @Test
        void testSettingsInitializedBeforePlayersLaunch() {
            Message<ServiceGameResponse> response = launch(serviceGameRequest(HOST, PLAYER));

            response.ack().toCompletableFuture().join();

            InOrder inOrder = inOrder(gameHandler, playerGameStates);
            inOrder.verify(gameHandler).initializeServiceRequestSettings(any(), any());
            inOrder.verify(playerGameStates).start(gameHandler, automaticLaunchDetails(HOST, 0), SERVICE_LAUNCH_ID);
        }

        @Test
        void testPlayersNotLaunchedUntilResponseAcked() {
            launch(serviceGameRequest(HOST, PLAYER));

            verify(playerGameStates, never()).start(any(), any(), any());
            verify(gameHandler, never()).closeGame();
        }

        @Test
        void testAckLaunchesPlayers() {
            Message<ServiceGameResponse> response = launch(serviceGameRequest(HOST, PLAYER));

            response.ack().toCompletableFuture().join();

            verify(playerGameStates).start(gameHandler, automaticLaunchDetails(HOST, 0), SERVICE_LAUNCH_ID);
            verify(playerGameStates).start(gameHandler, automaticLaunchDetails(PLAYER, 1), SERVICE_LAUNCH_ID);
            verify(gameHandler, never()).closeGame();
            verify(playerGameStates, never()).cancelStart(anyInt(), any());
        }

        @Test
        void testAckWithFailedPlayerLaunchClosesGame() {
            Message<ServiceGameResponse> response = launch(serviceGameRequest(HOST, PLAYER));
            when(playerGameStates.start(gameHandler, automaticLaunchDetails(PLAYER, 1), SERVICE_LAUNCH_ID)).thenReturn(
                    false);

            response.ack().toCompletableFuture().join();

            verify(gameHandler).closeGame();
            verify(playerGameStates).cancelStart(HOST.id(), SERVICE_LAUNCH_ID);
            verify(playerGameStates).cancelStart(PLAYER.id(), SERVICE_LAUNCH_ID);
        }

        @Test
        void testAckStopsLaunchingAfterFailedPlayerLaunch() {
            Message<ServiceGameResponse> response = launch(serviceGameRequest(HOST, PLAYER));
            when(playerGameStates.start(gameHandler, automaticLaunchDetails(HOST, 0), SERVICE_LAUNCH_ID)).thenReturn(
                    false);

            response.ack().toCompletableFuture().join();

            verify(playerGameStates, never()).start(gameHandler, automaticLaunchDetails(PLAYER, 1), SERVICE_LAUNCH_ID);
            verify(gameHandler).closeGame();
        }

        @Test
        void testAckWithPlayerLaunchErrorClosesGame() {
            Message<ServiceGameResponse> response = launch(serviceGameRequest(HOST, PLAYER));
            when(playerGameStates.start(gameHandler, automaticLaunchDetails(HOST, 0), SERVICE_LAUNCH_ID)).thenThrow(
                    new IllegalStateException("start failed"));

            response.ack().toCompletableFuture().join();

            verify(playerGameStates, never()).start(gameHandler, automaticLaunchDetails(PLAYER, 1), SERVICE_LAUNCH_ID);
            verify(gameHandler).closeGame();
            verify(playerGameStates).cancelStart(HOST.id(), SERVICE_LAUNCH_ID);
            verify(playerGameStates).cancelStart(PLAYER.id(), SERVICE_LAUNCH_ID);
        }

        @Test
        void testNackClosesGameAndCancelsLaunches() {
            Message<ServiceGameResponse> response = launch(serviceGameRequest(HOST, PLAYER));

            response.nack(new RuntimeException("not delivered")).toCompletableFuture().join();

            verify(playerGameStates, never()).start(any(), any(), any());
            verify(gameHandler).closeGame();
            verify(playerGameStates).cancelStart(HOST.id(), SERVICE_LAUNCH_ID);
            verify(playerGameStates).cancelStart(PLAYER.id(), SERVICE_LAUNCH_ID);
        }

        @Test
        void testLaunchRejectedWhenPlayerCannotPrepareLaunch() {
            when(playerGameStates.tryPrepareStart(PLAYER.id(), MATCHMAKER, SERVICE_LAUNCH_ID)).thenReturn(false);

            assertRejected(launch(serviceGameRequest(HOST, PLAYER)), HOST, PLAYER);
        }

        @Test
        void testLaunchRejectedWhenLeaderboardMissing() {
            when(gameObjectRepository.loadLeaderboard(GLOBAL.id())).thenReturn(null);

            assertRejectedBeforeLaunching(launch(serviceGameRequest(HOST, PLAYER)), HOST, PLAYER);
        }

        @Test
        void testLaunchRejectedWhenFeaturedModMissing() {
            when(gameObjectRepository.loadFeaturedMod(FAF_MOD.id())).thenReturn(null);

            assertRejectedBeforeLaunching(launch(serviceGameRequest(HOST, PLAYER)), HOST, PLAYER);
        }

        @Test
        void testLaunchRejectedWhenPlayerMissing() {
            when(gameObjectRepository.loadPlayer(PLAYER.id())).thenReturn(null);

            assertRejectedBeforeLaunching(launch(serviceGameRequest(HOST, PLAYER)), HOST, PLAYER);
        }

        @Test
        void testLaunchRejectedWhenLoadedPlayerDoesNotMatchRequest() {
            when(gameObjectRepository.loadPlayer(PLAYER.id())).thenReturn(new GamePlayer(3, "other"));

            assertRejectedBeforeLaunching(launch(serviceGameRequest(HOST, PLAYER)), HOST, PLAYER);
        }

        @Test
        void testLaunchRejectedWhenHostNotInGame() {
            ServiceGameRequest request = new ServiceGameRequest(SERVICE_REQUEST_ID, TITLE, MAP_NAME, MATCHMAKER,
                                                                GAME_OPTIONS, GLOBAL.id(), FAF_MOD.id(), HOST.id(),
                                                                List.of(new ServiceGameRequest.LaunchParameters(
                                                                        PLAYER_SESSION_ID, PLAYER.id(), 1, 2,
                                                                        Faction.UEF)));

            assertRejectedBeforeLaunching(launch(request), PLAYER);
        }

        @Test
        void testLaunchRejectedWithDuplicatePlayers() {
            assertRejectedBeforeLaunching(launch(serviceGameRequest(HOST, PLAYER, PLAYER)), HOST, PLAYER);
        }
    }

    static class Producers {

        /// Runs the ack and nack on the calling thread, so they have run once a test's join of them returns.
        @Produces
        @Dependent
        @GameLaunchExecutor
        ExecutorService launchExecutor() {
            return new CallerThreadExecutorService();
        }
    }
}
