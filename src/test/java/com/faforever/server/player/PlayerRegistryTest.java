package com.faforever.server.player;

import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.event.GameUpdateEvent;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.message.service.PlayerSessionState;
import com.faforever.server.message.service.RatingUpdate;
import com.faforever.server.player.dto.LeaderboardRating;
import com.faforever.server.player.event.PlayerEvent;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@NullMarked
@QuarkusComponentTest
class PlayerRegistryTest {

    private static final int PLAYER_ID = 1;
    private static final int GAME_ID = 10;
    private static final long SESSION_ID = 0;
    private static final String PLAYER_NAME = "test";
    private static final Leaderboard LEADERBOARD = new Leaderboard(1, "leaderboard");
    private static final int LEADERBOARD_MEAN = 1000;
    private static final int LEADERBOARD_DEVIATION = 100;
    private static final LeaderboardRating LEADERBOARD_RATING = new LeaderboardRating(LEADERBOARD.id(), LEADERBOARD_MEAN,
                                                                                     LEADERBOARD_DEVIATION);
    private static final String IP_ADDRESS = "127.0.0.1";
    private static final Instant INSTANT = Instant.now();

    @Inject
    PlayerRegistry playerRegistry;

    @InjectMock
    PlayerMetrics playerMetrics;

    @InjectMock
    private PlayerRegistryRepository playerRegistryRepository;
    @InjectMock
    private Event<PlayerEvent> playerEventSignal;
    @InjectMock
    private Emitter<Map<String, String>> playerConnectionsRequestEmitter;
    @InjectMock
    private Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter;

    private static GameInfo createGameInfo(int uid) {
        return createGameInfo(uid, "Game " + uid);
    }

    private static GameInfo createGameInfo(int uid, String title) {
        return new GameInfo(uid, title, "host", GameType.PlayerControlled.CUSTOM, 8, 1, GameVisibility.PUBLIC, false,
                            GameStatus.OPEN, "faf", LEADERBOARD.technicalName(), Map.of(), "scmp_007", INSTANT, null,
                            null, null, false, Map.of(), Set.of());
    }

    @Test
    void testExistingPlayersRegistered() {
        ClientProxy.unwrap(playerRegistry);
        verify(playerConnectionsRequestEmitter).send(Map.of());
    }

    @Nested
    class Unregistered {

        @Test
        void testRegisterSession() {
            Player player = new Player(PLAYER_ID, PLAYER_NAME);
            when(playerRegistryRepository.loadPlayer(PLAYER_ID)).thenReturn(Optional.of(player));

            Duration secondsToExpiry = Duration.ofSeconds(1);
            playerRegistry.handlePlayerSessionStatus(new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS,
                                                                            new PlayerSessionState.State.New(
                                                                                   secondsToExpiry)));

            PlayerRegistry.SessionDetails sessionDetails = playerRegistry.getSessionMap().get(SESSION_ID);
            assertNotNull(sessionDetails);
            assertEquals(INSTANT.plus(secondsToExpiry),
                         sessionDetails.getExpirationTime());
            assertEquals(PLAYER_ID, sessionDetails.getPlayerId());
            assertTrue(player.hasSession(SESSION_ID));
            verify(playerEventSignal).fire(
                    new PlayerSessionLifecycleEvent.New(PLAYER_ID, SESSION_ID, player.getLeaderboardRatings()));
            // The game list for a new session is sent by GameRegistry, which observes the event
            verifyNoInteractions(outboundEmitter);
        }

        @Test
        void testRegisterExistingSession() {
            Player player = new Player(PLAYER_ID, PLAYER_NAME);
            when(playerRegistryRepository.loadPlayer(PLAYER_ID)).thenReturn(Optional.of(player));

            playerRegistry.handlePlayerSessionStatus(new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS,
                                                                            new PlayerSessionState.State.Existing(
                                                                                    Duration.ofSeconds(1))));

            assertTrue(player.hasSession(SESSION_ID));
            // Games restored after a restart reconnect the player when their session is reported again
            verify(playerEventSignal).fire(new PlayerSessionLifecycleEvent.Existing(PLAYER_ID, SESSION_ID));
            verifyNoInteractions(outboundEmitter);
        }

        @Test
        void testRegisterSessionBadId() {
            assertThrows(IllegalStateException.class, () -> playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS,
                                           new PlayerSessionState.State.New(Duration.ofSeconds(1)))));
        }

        @Test
        void testUnregisterSession() {
            playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS, new PlayerSessionState.State.Gone()));

            assertThat(playerRegistry.getSessionMap().keySet(), hasSize(0));
        }

        @Test
        void testRatingUpdateOfOfflinePlayerIsIgnored() {
            playerRegistry.handleRatingUpdate(
                    new RatingUpdate(GAME_ID, PLAYER_ID, LEADERBOARD.technicalName(), 100, 10));

            assertTrue(playerRegistry.getPlayerIdMap().isEmpty());
            verify(playerRegistryRepository, never()).loadLeaderboard(anyString());
        }

        @Test
        void testSendDirtyGamesSelectiveGameNoPlayers() {
            playerRegistry.onGameUpdate(new GameUpdateEvent(createGameInfo(1), (_, _) -> true));

            playerRegistry.sendDirtyGames();

            verifyNoInteractions(outboundEmitter);
            assertTrue(playerRegistry.getDirtyGames().isEmpty());
        }
    }

    @Nested
    class Registered {

        final Player player = new Player(PLAYER_ID, PLAYER_NAME);

        @BeforeEach
        void setup() {
            when(playerRegistryRepository.loadPlayer(PLAYER_ID)).thenReturn(Optional.of(player));
            when(playerRegistryRepository.loadPlayerRatings(PLAYER_ID)).thenReturn(
                    List.of(LEADERBOARD_RATING));

            playerRegistry.handlePlayerSessionStatus(new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS,
                                                                            new PlayerSessionState.State.Existing(
                                                                                   Duration.ofSeconds(1))));
        }

        @Test
        void testDoubleRegistrationThrowsWhenDifferentPlayers() {
            when(playerRegistryRepository.loadPlayer(2)).thenReturn(
                    Optional.of(new Player(PLAYER_ID + 2, "other")));
            assertThrows(IllegalStateException.class, () -> playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(2, SESSION_ID, IP_ADDRESS,
                                           new PlayerSessionState.State.New(Duration.ofSeconds(1)))));
            assertThrows(IllegalStateException.class, () -> playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(2, SESSION_ID, IP_ADDRESS,
                                           new PlayerSessionState.State.Existing(Duration.ofSeconds(1)))));
        }

        @Test
        void testDoubleRegistrationDoesNotThrowWhenSamePlayer() {
            assertDoesNotThrow(() -> playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS,
                                           new PlayerSessionState.State.New(Duration.ofSeconds(1)))));
            assertDoesNotThrow(() -> playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS,
                                           new PlayerSessionState.State.Existing(Duration.ofSeconds(1)))));
        }

        @Test
        void testUnregisterSession() {
            playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS, new PlayerSessionState.State.Gone()));

            assertFalse(player.hasSession(SESSION_ID));
            assertFalse(playerRegistry.getSessionMap().containsKey(SESSION_ID));
            verify(playerEventSignal).fire(new PlayerSessionLifecycleEvent.Gone(PLAYER_ID, SESSION_ID));
        }

        @Test
        void testUnregisterNonRegisteredSession() {
            playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(PLAYER_ID, 2, IP_ADDRESS, new PlayerSessionState.State.Gone()));

            assertTrue(playerRegistry.getSessionMap().containsKey(SESSION_ID));
            assertTrue(player.hasSession(SESSION_ID));
            verify(playerEventSignal, never()).fire(new PlayerSessionLifecycleEvent.Gone(PLAYER_ID, SESSION_ID));
        }

        @Test
        void testUnregisterSessionMultipleSessions() {
            Duration secondsToExpiry = Duration.ofSeconds(1);
            long newSessionId = 2;
            playerRegistry.handlePlayerSessionStatus(new PlayerSessionState(PLAYER_ID, newSessionId, IP_ADDRESS,
                                                                            new PlayerSessionState.State.New(
                                                                                   secondsToExpiry)));

            Instant expirationTime = INSTANT.plus(secondsToExpiry);
            PlayerRegistry.SessionDetails sessionDetails = playerRegistry.getSessionMap().get(SESSION_ID);
            PlayerRegistry.SessionDetails newSessionDetailsBefore = playerRegistry.getSessionMap().get(newSessionId);
            assertNotNull(sessionDetails);
            assertNotNull(newSessionDetailsBefore);
            assertEquals(expirationTime, sessionDetails.getExpirationTime());
            assertEquals(expirationTime, newSessionDetailsBefore.getExpirationTime());
            assertEquals(PLAYER_ID, sessionDetails.getPlayerId());
            assertEquals(PLAYER_ID, newSessionDetailsBefore.getPlayerId());
            assertTrue(player.hasSession(SESSION_ID));
            assertTrue(player.hasSession(newSessionId));

            playerRegistry.handlePlayerSessionStatus(
                    new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS, new PlayerSessionState.State.Gone()));

            PlayerRegistry.SessionDetails newSessionDetailsAfter = playerRegistry.getSessionMap().get(newSessionId);
            assertNotNull(newSessionDetailsAfter);
            assertEquals(expirationTime, newSessionDetailsAfter.getExpirationTime());
            assertFalse(playerRegistry.getSessionMap().containsKey(SESSION_ID));
            assertFalse(playerRegistry.getSessionMap().containsKey(SESSION_ID));
            assertEquals(PLAYER_ID, newSessionDetailsAfter.getPlayerId());
            assertTrue(player.hasSession(newSessionId));
            assertFalse(player.hasSession(SESSION_ID));
            verify(playerEventSignal).fire(new PlayerSessionLifecycleEvent.Gone(PLAYER_ID, SESSION_ID));
            verify(playerEventSignal, never()).fire(new PlayerSessionLifecycleEvent.Gone(PLAYER_ID, newSessionId));
        }

        @Test
        void testRatingUpdateReplacesRating() {
            double mean = 100d;
            double deviation = 10d;
            when(playerRegistryRepository.loadLeaderboard(LEADERBOARD.technicalName())).thenReturn(LEADERBOARD);

            playerRegistry.handleRatingUpdate(
                    new RatingUpdate(GAME_ID, PLAYER_ID, LEADERBOARD.technicalName(), mean, deviation));

            assertEquals(new LeaderboardRating(LEADERBOARD.id(), mean, deviation), player.getRating(LEADERBOARD));
        }

        @Test
        void testRatingUpdateOnNewLeaderboardAddsRating() {
            Leaderboard otherLeaderboard = new Leaderboard(2, "other");
            when(playerRegistryRepository.loadLeaderboard(otherLeaderboard.technicalName())).thenReturn(
                    otherLeaderboard);

            playerRegistry.handleRatingUpdate(
                    new RatingUpdate(GAME_ID, PLAYER_ID, otherLeaderboard.technicalName(), 100, 10));

            assertEquals(new LeaderboardRating(otherLeaderboard.id(), 100, 10), player.getRating(otherLeaderboard));
            assertEquals(LEADERBOARD_RATING, player.getRating(LEADERBOARD));
        }

        @Test
        void testRatingUpdateForUnknownLeaderboardIsIgnored() {
            playerRegistry.handleRatingUpdate(new RatingUpdate(GAME_ID, PLAYER_ID, "unknown", 100, 10));

            assertEquals(Map.of(LEADERBOARD.id(), LEADERBOARD_RATING), player.getLeaderboardRatings());
        }

        @Test
        void testRatingUpdateOfOtherPlayerIsIgnored() {
            playerRegistry.handleRatingUpdate(
                    new RatingUpdate(GAME_ID, PLAYER_ID + 1, LEADERBOARD.technicalName(), 100, 10));

            assertEquals(LEADERBOARD_RATING, player.getRating(LEADERBOARD));
            verify(playerRegistryRepository, never()).loadLeaderboard(anyString());
        }

        @Test
        void testExpiredSession() {
            playerRegistry.handlePlayerSessionStatus(new PlayerSessionState(PLAYER_ID, SESSION_ID, IP_ADDRESS,
                                                                            new PlayerSessionState.State.Existing(
                                                                                   Duration.ofNanos(-1))));

            playerRegistry.removeExpiredSessions();

            assertFalse(player.hasSession(SESSION_ID));
            assertThat(playerRegistry.getSessionMap().keySet(), hasSize(0));
        }

        @Test
        void testNoExpiredSession() {
            playerRegistry.removeExpiredSessions();

            assertThat(playerRegistry.getSessionMap().keySet(), contains(SESSION_ID));
            assertTrue(player.hasSession(SESSION_ID));
        }

        @Test
        void testSendDirtyGamesNoDirtyGames() {
            playerRegistry.sendDirtyGames();

            verifyNoInteractions(outboundEmitter);
        }

        @Test
        void testSendDirtyGamesVisibleToAll() {
            GameInfo gameInfo = createGameInfo(1);
            playerRegistry.onGameUpdate(new GameUpdateEvent(gameInfo, PlayerGameFilter.VISIBLE_TO_ALL));

            playerRegistry.sendDirtyGames();

            verify(outboundEmitter).send(OutboundGameMessage.forAll(new GameMessage.GameInfoList(Set.of(gameInfo))));
            verifyNoMoreInteractions(outboundEmitter);
            assertTrue(playerRegistry.getDirtyGames().isEmpty());
        }

        @Test
        void testSendDirtyGamesVisibleToNone() {
            playerRegistry.onGameUpdate(new GameUpdateEvent(createGameInfo(1), PlayerGameFilter.VISIBLE_TO_NONE));

            playerRegistry.sendDirtyGames();

            verifyNoInteractions(outboundEmitter);
            assertTrue(playerRegistry.getDirtyGames().isEmpty());
        }

        @Test
        void testSendDirtyGamesSelectiveVisible() {
            GameInfo gameInfo = createGameInfo(1);
            playerRegistry.onGameUpdate(new GameUpdateEvent(gameInfo, (playerId, _) -> playerId == PLAYER_ID));

            playerRegistry.sendDirtyGames();

            verify(outboundEmitter).send(
                    OutboundGameMessage.forPlayer(PLAYER_ID, new GameMessage.GameInfoList(Set.of(gameInfo))));
            verifyNoMoreInteractions(outboundEmitter);
            assertTrue(playerRegistry.getDirtyGames().isEmpty());
        }

        @Test
        void testSendDirtyGamesSelectiveNotVisible() {
            playerRegistry.onGameUpdate(
                    new GameUpdateEvent(createGameInfo(1), (playerId, _) -> playerId != PLAYER_ID));

            playerRegistry.sendDirtyGames();

            verifyNoInteractions(outboundEmitter);
            assertTrue(playerRegistry.getDirtyGames().isEmpty());
        }

        @Test
        void testSendDirtyGamesSelectiveUsesPlayerRating() {
            GameInfo visibleGame = createGameInfo(1);
            GameInfo hiddenGame = createGameInfo(2);
            playerRegistry.onGameUpdate(new GameUpdateEvent(visibleGame, (_, ratingFunction) -> {
                LeaderboardRating rating = ratingFunction.apply(LEADERBOARD);
                return rating != null && rating.mean() >= LEADERBOARD_MEAN;
            }));
            playerRegistry.onGameUpdate(new GameUpdateEvent(hiddenGame, (_, ratingFunction) -> {
                LeaderboardRating rating = ratingFunction.apply(LEADERBOARD);
                return rating != null && rating.mean() > LEADERBOARD_MEAN;
            }));

            playerRegistry.sendDirtyGames();

            verify(outboundEmitter).send(
                    OutboundGameMessage.forPlayer(PLAYER_ID, new GameMessage.GameInfoList(Set.of(visibleGame))));
            verifyNoMoreInteractions(outboundEmitter);
        }

        @Test
        void testSendDirtyGamesMixedFilters() {
            GameInfo publicGame = createGameInfo(1);
            GameInfo selectiveGame = createGameInfo(2);
            playerRegistry.onGameUpdate(new GameUpdateEvent(publicGame, PlayerGameFilter.VISIBLE_TO_ALL));
            playerRegistry.onGameUpdate(new GameUpdateEvent(selectiveGame, (playerId, _) -> playerId == PLAYER_ID));
            playerRegistry.onGameUpdate(new GameUpdateEvent(createGameInfo(3), PlayerGameFilter.VISIBLE_TO_NONE));

            playerRegistry.sendDirtyGames();

            verify(outboundEmitter).send(OutboundGameMessage.forAll(new GameMessage.GameInfoList(Set.of(publicGame))));
            verify(outboundEmitter).send(
                    OutboundGameMessage.forPlayer(PLAYER_ID, new GameMessage.GameInfoList(Set.of(selectiveGame))));
            verifyNoMoreInteractions(outboundEmitter);
            assertTrue(playerRegistry.getDirtyGames().isEmpty());
        }

        @Test
        void testSendDirtyGamesOnlyLatestUpdateSent() {
            GameInfo latestGame = createGameInfo(1, "Updated");
            playerRegistry.onGameUpdate(new GameUpdateEvent(createGameInfo(1), PlayerGameFilter.VISIBLE_TO_ALL));
            playerRegistry.onGameUpdate(new GameUpdateEvent(latestGame, PlayerGameFilter.VISIBLE_TO_ALL));

            playerRegistry.sendDirtyGames();

            verify(outboundEmitter).send(OutboundGameMessage.forAll(new GameMessage.GameInfoList(Set.of(latestGame))));
            verifyNoMoreInteractions(outboundEmitter);
        }

        @Test
        void testSendDirtyGamesClearsSentGames() {
            GameInfo gameInfo = createGameInfo(1);
            playerRegistry.onGameUpdate(new GameUpdateEvent(gameInfo, PlayerGameFilter.VISIBLE_TO_ALL));

            playerRegistry.sendDirtyGames();
            playerRegistry.sendDirtyGames();

            verify(outboundEmitter).send(OutboundGameMessage.forAll(new GameMessage.GameInfoList(Set.of(gameInfo))));
            verifyNoMoreInteractions(outboundEmitter);
        }
    }

    static class InstantProducer {
        @Produces
        InstantSource instantSource() {
            return Clock.fixed(INSTANT, ZoneOffset.UTC);
        }
    }
}
