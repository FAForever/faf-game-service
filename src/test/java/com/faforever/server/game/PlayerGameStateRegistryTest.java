package com.faforever.server.game;

import com.faforever.server.game.PlayerGameState.Locked;
import com.faforever.server.game.PlayerGameState.Playing;
import com.faforever.server.game.PlayerGameState.StartId;
import com.faforever.server.game.PlayerGameState.Starting;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.event.GamePlayerEvent;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import com.faforever.server.testutil.ManualInstantSource;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
class PlayerGameStateRegistryTest {

    private static final int PLAYER_ID = 1;
    private static final int OTHER_PLAYER_ID = 2;
    private static final int GAME_ID = 100;
    private static final int OTHER_GAME_ID = 101;
    private static final Duration LOCK_DURATION = Duration.ofSeconds(30);
    private static final GameType.ServiceControlled MATCHMAKER = new GameType.ServiceControlled("matchmaker");
    private static final GameType.ServiceControlled TOURNAMENT = new GameType.ServiceControlled("tournament");
    private static final StartId LAUNCH_ID = new StartId.Service("request");
    private static final StartId OTHER_LAUNCH_ID = new StartId.Service("other-request");
    private static final long SESSION_ID = 10;
    private static final PlayerLaunchDetails PLAYER_LAUNCH_DETAILS =
            new PlayerLaunchDetails.Manual(SESSION_ID, new GamePlayer(PLAYER_ID, "player"));

    @Inject
    PlayerGameStateRegistry registry;
    @Inject
    ManualInstantSource instantSource;
    @InjectMock
    GameMetrics gameMetrics;

    @InjectMock
    GameRegistry gameRegistry;
    @InjectMock
    GameObjectRepository gameObjectRepository;

    private Locked lockedFromNow(GameType.ServiceControlled gameType) {
        return new Locked(gameType, instantSource.instant().plus(LOCK_DURATION));
    }

    private boolean lock(GameType.ServiceControlled gameType) {
        return registry.tryLock(PLAYER_ID, gameType, LOCK_DURATION);
    }

    private boolean prepareLaunch(StartId startId) {
        return registry.tryPrepareStart(PLAYER_ID, MATCHMAKER, startId);
    }

    private static GameHandler gameHandler() {
        GameHandler gameHandler = Mockito.mock(GameHandler.class);
        when(gameHandler.getGameId()).thenReturn(GAME_ID);
        when(gameHandler.startPlayer(any())).thenReturn(GameHandler.StartResult.STARTED);
        return gameHandler;
    }

    private void play(int gameId) {
        assertTrue(registry.tryRestore(PLAYER_ID, gameId));
    }

    private void assertState(PlayerGameState state) {
        assertEquals(Map.of(PLAYER_ID, state), registry.getStates());
    }

    private void assertNoState() {
        assertEquals(Map.of(), registry.getStates());
    }

    @Nested
    class Lock {

        @Test
        void testLockFreePlayer() {
            assertTrue(lock(MATCHMAKER));

            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testLockAgainExtendsExpiry() {
            lock(MATCHMAKER);
            instantSource.advance(Duration.ofSeconds(10));

            assertTrue(lock(MATCHMAKER));

            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testLockForOtherGameTypeRejected() {
            lock(MATCHMAKER);
            Locked existingLock = lockedFromNow(MATCHMAKER);

            assertFalse(lock(TOURNAMENT));

            assertState(existingLock);
        }

        @Test
        void testLockAtExpirationTimeNoLongerBlocksOtherGameType() {
            lock(MATCHMAKER);
            instantSource.advance(LOCK_DURATION);

            assertTrue(lock(TOURNAMENT));

            assertState(lockedFromNow(TOURNAMENT));
        }

        @Test
        void testExpiredLockReplacedByOtherGameType() {
            lock(MATCHMAKER);
            instantSource.advance(LOCK_DURATION);

            assertTrue(lock(TOURNAMENT));

            assertState(lockedFromNow(TOURNAMENT));
        }

        @Test
        void testLockWhileLaunchingRejected() {
            prepareLaunch(LAUNCH_ID);

            assertFalse(lock(MATCHMAKER));

            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testLockWhilePlayingRejected() {
            play(GAME_ID);

            assertFalse(lock(MATCHMAKER));

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testLockDoesNotAffectOtherPlayers() {
            registry.tryLock(OTHER_PLAYER_ID, TOURNAMENT, LOCK_DURATION);

            assertTrue(lock(MATCHMAKER));

            assertEquals(Map.of(PLAYER_ID, lockedFromNow(MATCHMAKER), OTHER_PLAYER_ID, lockedFromNow(TOURNAMENT)),
                         registry.getStates());
        }
    }

    @Nested
    class ReleaseLock {

        @Test
        void testReleaseLock() {
            lock(MATCHMAKER);

            registry.releaseLock(PLAYER_ID, MATCHMAKER);

            assertNoState();
        }

        @Test
        void testReleaseLockForOtherGameTypeKeepsLock() {
            lock(MATCHMAKER);

            registry.releaseLock(PLAYER_ID, TOURNAMENT);

            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testReleaseLockWithoutLock() {
            registry.releaseLock(PLAYER_ID, MATCHMAKER);

            assertNoState();
        }

        @Test
        void testReleaseLockWhileLaunchingKeepsLaunching() {
            prepareLaunch(LAUNCH_ID);

            registry.releaseLock(PLAYER_ID, MATCHMAKER);

            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testReleaseLockWhilePlayingKeepsPlaying() {
            play(GAME_ID);

            registry.releaseLock(PLAYER_ID, MATCHMAKER);

            assertState(new Playing(GAME_ID));
        }
    }

    @Nested
    class PrepareLaunch {

        @Test
        void testPrepareLaunchFreePlayer() {
            assertTrue(prepareLaunch(LAUNCH_ID));

            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testPrepareLaunchConsumesLockOfSameGameType() {
            lock(MATCHMAKER);

            assertTrue(prepareLaunch(LAUNCH_ID));

            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testPrepareLaunchWhileLockedForOtherGameTypeRejected() {
            lock(TOURNAMENT);

            assertFalse(prepareLaunch(LAUNCH_ID));

            assertState(lockedFromNow(TOURNAMENT));
        }

        @Test
        void testPreparePlayerControlledLaunchWhileLockedRejected() {
            lock(MATCHMAKER);

            assertFalse(registry.tryPrepareStart(PLAYER_ID, GameType.PlayerControlled.CUSTOM, LAUNCH_ID));

            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testPrepareLaunchWithExpiredLockForOtherGameType() {
            lock(TOURNAMENT);
            instantSource.advance(LOCK_DURATION);

            assertTrue(prepareLaunch(LAUNCH_ID));

            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testPrepareLaunchWhileLaunchingRejected() {
            prepareLaunch(LAUNCH_ID);

            assertFalse(prepareLaunch(OTHER_LAUNCH_ID));

            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testPrepareLaunchWhilePlayingRejected() {
            play(GAME_ID);

            assertFalse(prepareLaunch(LAUNCH_ID));

            assertState(new Playing(GAME_ID));
        }
    }

    @Nested
    class CancelLaunch {

        @Test
        void testCancelLaunch() {
            prepareLaunch(LAUNCH_ID);

            registry.cancelStart(PLAYER_ID, LAUNCH_ID);

            assertNoState();
        }

        @Test
        void testCancelLaunchDoesNotRestoreConsumedLock() {
            lock(MATCHMAKER);
            prepareLaunch(LAUNCH_ID);

            registry.cancelStart(PLAYER_ID, LAUNCH_ID);

            assertNoState();
        }

        @Test
        void testCancelOtherLaunchKeepsLaunching() {
            prepareLaunch(LAUNCH_ID);

            registry.cancelStart(PLAYER_ID, OTHER_LAUNCH_ID);

            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testCancelLaunchAfterLaunchCompletedKeepsPlaying() {
            prepareLaunch(LAUNCH_ID);
            registry.start(gameHandler(), PLAYER_LAUNCH_DETAILS, LAUNCH_ID);

            registry.cancelStart(PLAYER_ID, LAUNCH_ID);

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testCancelLaunchKeepsLock() {
            lock(MATCHMAKER);

            registry.cancelStart(PLAYER_ID, LAUNCH_ID);

            assertState(lockedFromNow(MATCHMAKER));
        }
    }

    @Nested
    class Launch {

        private final GameHandler gameHandler = gameHandler();

        @Test
        void testLaunch() {
            prepareLaunch(LAUNCH_ID);

            assertTrue(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, LAUNCH_ID));

            verify(gameHandler).startPlayer(PLAYER_LAUNCH_DETAILS);
            assertState(new Playing(GAME_ID));
        }

        @Test
        void testLaunchForOtherLaunchRejected() {
            prepareLaunch(LAUNCH_ID);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, OTHER_LAUNCH_ID));

            verify(gameHandler, never()).startPlayer(any());
            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testLaunchFreePlayerWithLaunchIdRejected() {
            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, LAUNCH_ID));

            verify(gameHandler, never()).startPlayer(any());
            assertNoState();
        }

        @Test
        void testLaunchWhileLockedRejected() {
            lock(MATCHMAKER);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, LAUNCH_ID));

            verify(gameHandler, never()).startPlayer(any());
            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testLaunchWhilePlayingRejected() {
            play(OTHER_GAME_ID);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, LAUNCH_ID));

            verify(gameHandler, never()).startPlayer(any());
            assertState(new Playing(OTHER_GAME_ID));
        }

        @Test
        void testLaunchFailureRemovesPlayingState() {
            prepareLaunch(LAUNCH_ID);
            when(gameHandler.startPlayer(PLAYER_LAUNCH_DETAILS)).thenReturn(GameHandler.StartResult.REJECTED);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, LAUNCH_ID));

            assertNoState();
        }

        @Test
        void testLaunchFreePlayerWithoutLaunchId() {
            assertTrue(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, null));

            verify(gameHandler).startPlayer(PLAYER_LAUNCH_DETAILS);
            assertState(new Playing(GAME_ID));
        }

        @Test
        void testLaunchWithExpiredLockWithoutLaunchId() {
            lock(MATCHMAKER);
            instantSource.advance(LOCK_DURATION);

            assertTrue(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, null));

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testLaunchWhileLockedWithoutLaunchIdRejected() {
            lock(MATCHMAKER);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, null));

            verify(gameHandler, never()).startPlayer(any());
            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testLaunchWhileLaunchingWithoutLaunchIdRejected() {
            prepareLaunch(LAUNCH_ID);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, null));

            verify(gameHandler, never()).startPlayer(any());
            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testLaunchWhilePlayingWithoutLaunchIdRejected() {
            play(OTHER_GAME_ID);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, null));

            verify(gameHandler, never()).startPlayer(any());
            assertState(new Playing(OTHER_GAME_ID));
        }

        @Test
        void testLaunchFailureWithoutLaunchIdRemovesPlayingState() {
            when(gameHandler.startPlayer(PLAYER_LAUNCH_DETAILS)).thenReturn(GameHandler.StartResult.REJECTED);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, null));

            assertNoState();
        }

        @Test
        void testLaunchPlayerAlreadyInGameKeepsPlayingState() {
            when(gameHandler.startPlayer(PLAYER_LAUNCH_DETAILS)).thenReturn(GameHandler.StartResult.ALREADY_IN_GAME);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, null));

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testLaunchPlayerAlreadyInGameWithLaunchIdKeepsPlayingState() {
            prepareLaunch(LAUNCH_ID);
            when(gameHandler.startPlayer(PLAYER_LAUNCH_DETAILS)).thenReturn(GameHandler.StartResult.ALREADY_IN_GAME);

            assertFalse(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, LAUNCH_ID));

            assertState(new Playing(GAME_ID));
        }
    }

    @Nested
    class Restore {

        @Test
        void testRestoreFreePlayer() {
            assertTrue(registry.tryRestore(PLAYER_ID, GAME_ID));

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testRestoreWhilePlayingSameGame() {
            play(GAME_ID);

            assertTrue(registry.tryRestore(PLAYER_ID, GAME_ID));

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testRestoreWhilePlayingOtherGameRejected() {
            play(OTHER_GAME_ID);

            assertFalse(registry.tryRestore(PLAYER_ID, GAME_ID));

            assertState(new Playing(OTHER_GAME_ID));
        }

        @Test
        void testRestoreWhileLockedRejected() {
            lock(MATCHMAKER);

            assertFalse(registry.tryRestore(PLAYER_ID, GAME_ID));

            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testRestoreWithExpiredLock() {
            lock(MATCHMAKER);
            instantSource.advance(LOCK_DURATION);

            assertTrue(registry.tryRestore(PLAYER_ID, GAME_ID));

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testRestoreWhileLaunchingRejected() {
            prepareLaunch(LAUNCH_ID);

            assertFalse(registry.tryRestore(PLAYER_ID, GAME_ID));

            assertState(new Starting(LAUNCH_ID));
        }
    }

    @Nested
    class Removal {

        @Test
        void testLeftGameRemovesPlaying() {
            play(GAME_ID);

            registry.onPlayerLeftGame(new GamePlayerEvent.Left(GAME_ID, PLAYER_ID));

            assertNoState();
        }

        @Test
        void testLeftOtherGameKeepsPlaying() {
            play(GAME_ID);

            registry.onPlayerLeftGame(new GamePlayerEvent.Left(OTHER_GAME_ID, PLAYER_ID));

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testLeftGameKeepsLock() {
            lock(MATCHMAKER);

            registry.onPlayerLeftGame(new GamePlayerEvent.Left(GAME_ID, PLAYER_ID));

            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testLeftGameKeepsLaunching() {
            prepareLaunch(LAUNCH_ID);

            registry.onPlayerLeftGame(new GamePlayerEvent.Left(GAME_ID, PLAYER_ID));

            assertState(new Starting(LAUNCH_ID));
        }
    }

    @Nested
    class GetGame {

        @Test
        void testGetGameWhilePlaying() {
            GameHandler gameHandler = gameHandler();
            when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
            play(GAME_ID);

            assertSame(gameHandler, registry.getGame(PLAYER_ID));
        }

        @Test
        void testGetGameWhilePlayingRemovedGame() {
            play(GAME_ID);

            assertNull(registry.getGame(PLAYER_ID));
        }

        @Test
        void testGetGameWhileLocked() {
            lock(MATCHMAKER);

            assertNull(registry.getGame(PLAYER_ID));
            verify(gameRegistry, never()).get(anyInt());
        }

        @Test
        void testGetGameWhileLaunching() {
            prepareLaunch(LAUNCH_ID);

            assertNull(registry.getGame(PLAYER_ID));
            verify(gameRegistry, never()).get(anyInt());
        }

        @Test
        void testGetGameFreePlayer() {
            assertNull(registry.getGame(PLAYER_ID));
            verify(gameRegistry, never()).get(anyInt());
        }
    }

    @Nested
    class SessionExisting {

        private void sessionExisting() {
            registry.onSessionExisting(new PlayerSessionLifecycleEvent.Existing(PLAYER_ID, SESSION_ID));
        }

        @Test
        void testExistingSessionConfirmsSessionToGame() {
            GameHandler gameHandler = gameHandler();
            when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
            play(GAME_ID);

            sessionExisting();

            verify(gameHandler).refreshPlayerSession(PLAYER_ID, SESSION_ID);
            assertState(new Playing(GAME_ID));
        }

        @Test
        void testExistingSessionOfFreePlayer() {
            sessionExisting();

            verify(gameRegistry, never()).get(anyInt());
            assertNoState();
        }
    }

    @Nested
    class SessionGone {

        private void sessionGone() {
            registry.onSessionGone(new PlayerSessionLifecycleEvent.Gone(PLAYER_ID, SESSION_ID));
        }

        @Test
        void testSessionGoneMarksPlayerDisconnectedAndKeepsPlaying() {
            GameHandler gameHandler = gameHandler();
            when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
            when(gameHandler.removePlayerSession(SESSION_ID, PLAYER_ID)).thenReturn(true);
            play(GAME_ID);

            sessionGone();

            verify(gameObjectRepository).evictPlayerFromCache(PLAYER_ID);
            verify(gameHandler).removePlayerSession(SESSION_ID, PLAYER_ID);
            assertState(new Playing(GAME_ID));
        }

        @Test
        void testSessionReportedAgainAfterGoneReconnectsToGame() {
            GameHandler gameHandler = gameHandler();
            when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
            when(gameHandler.removePlayerSession(SESSION_ID, PLAYER_ID)).thenReturn(true);
            play(GAME_ID);
            sessionGone();

            registry.onSessionExisting(new PlayerSessionLifecycleEvent.Existing(PLAYER_ID, SESSION_ID));

            verify(gameHandler).refreshPlayerSession(PLAYER_ID, SESSION_ID);
            assertState(new Playing(GAME_ID));
        }

        @Test
        void testSessionGoneForRemovedGameLeavesPlayingForCleanup() {
            play(GAME_ID);

            sessionGone();

            verify(gameObjectRepository).evictPlayerFromCache(PLAYER_ID);
            assertState(new Playing(GAME_ID));
        }

        @Test
        void testSessionGoneKeepsLock() {
            lock(MATCHMAKER);

            sessionGone();

            verify(gameRegistry, never()).get(anyInt());
            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testSessionGoneKeepsLaunching() {
            prepareLaunch(LAUNCH_ID);

            sessionGone();

            verify(gameRegistry, never()).get(anyInt());
            assertState(new Starting(LAUNCH_ID));
        }

        @Test
        void testSessionGoneFreePlayer() {
            sessionGone();

            verify(gameObjectRepository).evictPlayerFromCache(PLAYER_ID);
            verify(gameRegistry, never()).get(anyInt());
            assertNoState();
        }

        @Test
        void testSessionGoneKeepsOtherPlayers() {
            registry.tryLock(OTHER_PLAYER_ID, MATCHMAKER, LOCK_DURATION);

            sessionGone();

            assertEquals(Map.of(OTHER_PLAYER_ID, lockedFromNow(MATCHMAKER)), registry.getStates());
        }
    }

    /// A player whose session ended without restoring their connection must eventually be free to start a new game.
    @Nested
    class StartAfterDisconnect {

        private static final StartId HOST_START_ID = new StartId.Host("host-request");

        private final GameHandler gameHandler = gameHandler();

        private void sessionGone(long sessionId) {
            registry.onSessionGone(new PlayerSessionLifecycleEvent.Gone(PLAYER_ID, sessionId));
        }

        private boolean canStart() {
            return registry.tryPrepareStart(PLAYER_ID, GameType.PlayerControlled.CUSTOM, HOST_START_ID);
        }

        private void playDisconnectedGame() {
            when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
            when(gameHandler.releaseDisconnectedPlayer(PLAYER_ID)).thenReturn(true);
            play(GAME_ID);
            sessionGone(SESSION_ID);
        }

        @Test
        void testHostingAfterDisconnectLeavesGame() {
            playDisconnectedGame();

            assertTrue(canStart());

            verify(gameHandler).releaseDisconnectedPlayer(PLAYER_ID);
            assertState(new Starting(HOST_START_ID));
        }

        @Test
        void testJoiningAfterDisconnectLeavesGame() {
            playDisconnectedGame();
            GameHandler otherGame = Mockito.mock(GameHandler.class);
            when(otherGame.getGameId()).thenReturn(OTHER_GAME_ID);
            when(otherGame.startPlayer(any())).thenReturn(GameHandler.StartResult.STARTED);

            assertTrue(registry.start(otherGame, PLAYER_LAUNCH_DETAILS, null));

            verify(gameHandler).releaseDisconnectedPlayer(PLAYER_ID);
            assertState(new Playing(OTHER_GAME_ID));
        }

        @Test
        void testRejoiningSameGameAfterDisconnectStartsPlayerAgain() {
            playDisconnectedGame();

            assertTrue(registry.start(gameHandler, PLAYER_LAUNCH_DETAILS, null));

            verify(gameHandler).releaseDisconnectedPlayer(PLAYER_ID);
            verify(gameHandler).startPlayer(PLAYER_LAUNCH_DETAILS);
            assertState(new Playing(GAME_ID));
        }

        @Test
        void testLockingAfterDisconnectLeavesGame() {
            playDisconnectedGame();

            assertTrue(lock(MATCHMAKER));

            assertState(lockedFromNow(MATCHMAKER));
        }

        @Test
        void testStartingWhileConnectedToGameRejected() {
            when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
            when(gameHandler.releaseDisconnectedPlayer(PLAYER_ID)).thenReturn(false);
            play(GAME_ID);

            assertFalse(canStart());

            assertState(new Playing(GAME_ID));
        }

        @Test
        void testRestoringAfterDisconnectKeepsGame() {
            playDisconnectedGame();

            assertTrue(registry.tryRestore(PLAYER_ID, GAME_ID));

            verify(gameHandler, never()).releaseDisconnectedPlayer(anyInt());
            assertState(new Playing(GAME_ID));
        }

        @Test
        void testDisconnectFromRemovedGameFreesPlayerAfterCleanup() {
            when(gameRegistry.contains(GAME_ID)).thenReturn(false);
            play(GAME_ID);
            sessionGone(SESSION_ID);

            assertFalse(canStart());

            registry.cleanUpExpiredStates();

            assertTrue(canStart());
        }

        @Test
        void testGameClosingFreesDisconnectedPlayer() {
            when(gameRegistry.get(GAME_ID)).thenReturn(gameHandler);
            when(gameRegistry.contains(GAME_ID)).thenReturn(true);
            play(GAME_ID);
            sessionGone(SESSION_ID);

            registry.onPlayerLeftGame(new GamePlayerEvent.Left(GAME_ID, PLAYER_ID));

            assertTrue(canStart());
        }

        @Test
        void testLockKeptAfterDisconnectStopsBlockingOnceExpired() {
            lock(MATCHMAKER);
            sessionGone(SESSION_ID);

            assertFalse(canStart());

            instantSource.advance(LOCK_DURATION);

            assertTrue(canStart());
        }
    }

    @Nested
    class Cleanup {

        @Test
        void testLockNotRemovedBeforeExpirationTime() {
            lock(MATCHMAKER);
            Locked existingLock = lockedFromNow(MATCHMAKER);
            instantSource.advance(LOCK_DURATION.minusNanos(1));

            registry.cleanUpExpiredStates();

            assertState(existingLock);
        }

        @Test
        void testLockRemovedAtExpirationTime() {
            lock(MATCHMAKER);
            instantSource.advance(LOCK_DURATION);

            registry.cleanUpExpiredStates();

            assertNoState();
        }

        @Test
        void testExpiredLockRemoved() {
            lock(MATCHMAKER);
            instantSource.advance(LOCK_DURATION);

            registry.cleanUpExpiredStates();

            assertNoState();
        }

        @Test
        void testRemoveExpiredLocksKeepsOtherStates() {
            when(gameRegistry.contains(GAME_ID)).thenReturn(true);
            lock(MATCHMAKER);
            registry.tryRestore(OTHER_PLAYER_ID, GAME_ID);
            instantSource.advance(LOCK_DURATION);

            registry.cleanUpExpiredStates();

            assertEquals(Map.of(OTHER_PLAYER_ID, new Playing(GAME_ID)), registry.getStates());
        }

        @Test
        void testPlayingStateOfNonExistentGameRemoved() {
            when(gameRegistry.contains(OTHER_GAME_ID)).thenReturn(true);
            play(GAME_ID);
            registry.tryRestore(OTHER_PLAYER_ID, OTHER_GAME_ID);

            registry.cleanUpExpiredStates();

            assertEquals(Map.of(OTHER_PLAYER_ID, new Playing(OTHER_GAME_ID)), registry.getStates());
        }

        @Test
        void testCleanUpKeepsUnexpiredLocksAndLaunchingStates() {
            lock(MATCHMAKER);
            registry.tryPrepareStart(OTHER_PLAYER_ID, MATCHMAKER, LAUNCH_ID);

            registry.cleanUpExpiredStates();

            assertEquals(Map.of(PLAYER_ID, lockedFromNow(MATCHMAKER), OTHER_PLAYER_ID, new Starting(LAUNCH_ID)),
                         registry.getStates());
        }
    }

    @Test
    void testPlayerGameStatesGaugeReadsLiveStates() {
        play(GAME_ID);
        ArgumentCaptor<Map<Integer, PlayerGameState>> states = ArgumentCaptor.captor();
        verify(gameMetrics).registerPlayerGameStates(states.capture());

        registry.tryLock(OTHER_PLAYER_ID, MATCHMAKER, LOCK_DURATION);

        assertEquals(registry.getStates(), states.getValue());
    }

    static class InstantSourceProducer {
        @Produces
        @Singleton
        ManualInstantSource instantSource() {
            return new ManualInstantSource();
        }
    }
}
