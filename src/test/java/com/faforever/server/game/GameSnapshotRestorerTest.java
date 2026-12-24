package com.faforever.server.game;

import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.testutil.ManualInstantSource;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.TestConfigProperty;
import io.smallrye.reactive.messaging.ChannelRegistry;
import io.smallrye.reactive.messaging.PausableChannel;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
@TestConfigProperty(key = "faf.game-snapshot.max-age", value = "10m")
class GameSnapshotRestorerTest {

    private static final Duration MAX_AGE = Duration.ofMinutes(10);
    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");
    private static final GameSnapshot SNAPSHOT = GameSnapshotSerializationTest.SNAPSHOT;
    private static final int GAME_ID = SNAPSHOT.gameId();
    private static final int PLAYER_ID = SNAPSHOT.players().getFirst().player().id();

    @Inject
    GameSnapshotRestorer restorer;

    @InjectMock
    GameSnapshotRecorder snapshotRecorder;
    @InjectMock
    GameRegistry gameRegistry;
    @InjectMock
    PlayerGameStateRegistry playerGameStates;
    @InjectMock
    ChannelRegistry channelRegistry;

    private final GameHandler gameHandler = Mockito.mock(GameHandler.class);
    private final PausableChannel pausedChannel = Mockito.mock(PausableChannel.class);

    @BeforeEach
    void setUp() {
        when(gameRegistry.restore(SNAPSHOT)).thenReturn(gameHandler);
        when(playerGameStates.tryRestore(anyInt(), anyInt())).thenReturn(true);
        when(channelRegistry.getPausable(anyString())).thenReturn(pausedChannel);
    }

    private void recorded(Instant recordedAt) {
        when(snapshotRecorder.loadAll()).thenReturn(List.of(new GameSnapshotRecorder.Recorded(SNAPSHOT, recordedAt)));
    }

    private static GameSnapshot snapshot(int gameId) {
        return new GameSnapshot(gameId, SNAPSHOT.state(), SNAPSHOT.hostedAt(), SNAPSHOT.launchedAt(),
                                SNAPSHOT.details(), List.of(), SNAPSHOT.settings(),
                                SNAPSHOT.results(), SNAPSHOT.peerConnections());
    }

    @Test
    void testRestoresPlayersThenGame() {
        recorded(NOW);

        restorer.restore();

        InOrder inOrder = inOrder(playerGameStates, gameRegistry);
        inOrder.verify(playerGameStates).tryRestore(PLAYER_ID, GAME_ID);
        inOrder.verify(gameRegistry).restore(SNAPSHOT);
    }

    @Test
    void testRecentGameIsNotClosed() {
        recorded(NOW.minus(MAX_AGE));

        restorer.restore();

        verify(gameHandler, never()).closeGame();
    }

    @Test
    void testStaleGameIsClosed() {
        recorded(NOW.minus(MAX_AGE).minusSeconds(1));

        restorer.restore();

        InOrder inOrder = inOrder(gameRegistry, gameHandler);
        inOrder.verify(gameRegistry).restore(SNAPSHOT);
        inOrder.verify(gameHandler, times(1)).closeGame();
    }

    @Test
    void testStartupResumesThePausedConsumersAfterRestoring() {
        recorded(NOW);

        restorer.restoreOnStart(new StartupEvent());

        InOrder inOrder = inOrder(gameRegistry, pausedChannel);
        inOrder.verify(gameRegistry).restore(SNAPSHOT);
        inOrder.verify(pausedChannel, times(GameSnapshotRestorer.PAUSED_CHANNELS.size())).resume();
        GameSnapshotRestorer.PAUSED_CHANNELS.forEach(channel -> verify(channelRegistry).getPausable(channel));
    }

    @Test
    void testStartupResumesThePausedConsumersWhenRestoringFails() {
        when(snapshotRecorder.loadAll()).thenThrow(new IllegalStateException("database down"));

        assertThrows(IllegalStateException.class, () -> restorer.restoreOnStart(new StartupEvent()));

        verify(pausedChannel, times(GameSnapshotRestorer.PAUSED_CHANNELS.size())).resume();
    }

    @Test
    void testStartupFailsWhenAChannelIsNotPausable() {
        when(snapshotRecorder.loadAll()).thenReturn(List.of());
        when(channelRegistry.getPausable("gpg-inbound")).thenReturn(null);

        assertThrows(IllegalStateException.class, () -> restorer.restoreOnStart(new StartupEvent()));
    }

    @Test
    void testPlayerInAnotherStateStillRestoresGame() {
        recorded(NOW);
        when(playerGameStates.tryRestore(PLAYER_ID, GAME_ID)).thenReturn(false);

        restorer.restore();

        verify(gameRegistry).restore(SNAPSHOT);
    }

    @Test
    void testGameThatFailsToRestoreDoesNotStopOthers() {
        GameSnapshot failing = snapshot(GAME_ID + 1);
        when(gameRegistry.restore(failing)).thenThrow(new IllegalStateException("broken"));
        when(snapshotRecorder.loadAll()).thenReturn(List.of(new GameSnapshotRecorder.Recorded(failing, NOW),
                                                            new GameSnapshotRecorder.Recorded(SNAPSHOT, NOW)));

        restorer.restore();

        verify(gameRegistry).restore(SNAPSHOT);
    }

    static class InstantSourceProducer {
        @Produces
        @Singleton
        ManualInstantSource instantSource() {
            return new ManualInstantSource(NOW);
        }
    }
}
