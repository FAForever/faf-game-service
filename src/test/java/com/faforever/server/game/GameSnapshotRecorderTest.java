package com.faforever.server.game;

import com.faforever.server.domain.GameSnapshotEntity;
import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.setting.FAFMap;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.game.event.GameSnapshotEvent;
import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.testutil.ManualInstantSource;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.TestConfigProperty;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.skyscreamer.jsonassert.JSONAssert;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
@TestConfigProperty(key = "faf.game-snapshot.max-snapshot-write-attempts", value = "3")
@TestConfigProperty(key = "faf.game-snapshot.snapshot-write-retry-backoff", value = "0ms")
class GameSnapshotRecorderTest {

    private static final GameSnapshot SNAPSHOT = GameSnapshotSerializationTest.SNAPSHOT;
    private static final GameSnapshotEvent SNAPSHOT_EVENT = new GameSnapshotEvent(SNAPSHOT);
    private static final int GAME_ID = SNAPSHOT.gameId();

    @Inject
    GameSnapshotRecorder recorder;
    @Inject
    Event<GameSnapshotEvent> snapshotEvent;
    @Inject
    Event<GameLifecycleEvent> lifecycleEvent;
    @Inject
    QueuedExecutorService writer;
    @Inject
    ManualInstantSource instantSource;
    @InjectMock
    GameMetrics gameMetrics;

    @InjectMock
    GameSnapshotRepository repository;

    private static GameSnapshotEvent snapshotIn(GameHandlerState state) {
        return new GameSnapshotEvent(
                new GameSnapshot(GAME_ID, state, SNAPSHOT.hostedAt(), SNAPSHOT.launchedAt(), SNAPSHOT.details(),
                                 SNAPSHOT.players(), SNAPSHOT.settings(), SNAPSHOT.results(),
                                 SNAPSHOT.peerConnections()));
    }

    private void closed(int gameId) {
        lifecycleEvent.fire(new GameLifecycleEvent.Cancelled(gameId, Set.of()));
    }

    private List<GameSnapshotEntity> savedEntities(int times) {
        ArgumentCaptor<GameSnapshotEntity> captor = ArgumentCaptor.captor();
        verify(repository, times(times)).save(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void testSaveWritesSnapshotAsJson() throws JSONException {
        snapshotEvent.fire(SNAPSHOT_EVENT);
        verify(repository, never()).save(any());

        writer.runAll();

        GameSnapshotEntity entity = savedEntities(1).getFirst();
        verify(gameMetrics).recordSnapshotWrite("save", true);
        assertThat(entity.getGameId(), is(GAME_ID));
        assertThat(entity.getFormatVersion(), is(GameSnapshotRecorder.FORMAT_VERSION));
        assertThat(entity.getRecordedAt(), is(instantSource.instant()));
        JSONAssert.assertEquals(GameSnapshotSerializationTest.JSON, entity.getSnapshot(), true);
    }

    @Test
    void testLaterSaveReplacesWaitingSave() {
        snapshotEvent.fire(snapshotIn(GameHandlerState.LOBBY));
        instantSource.advance(Duration.ofSeconds(1));
        snapshotEvent.fire(snapshotIn(GameHandlerState.LIVE));

        writer.runAll();

        GameSnapshotEntity entity = savedEntities(1).getFirst();
        assertThat(entity.getSnapshot().contains("\"LIVE\""), is(true));
        assertThat(entity.getRecordedAt(), is(instantSource.instant()));
    }

    @Test
    void testDeleteReplacesWaitingSave() {
        snapshotEvent.fire(SNAPSHOT_EVENT);
        closed(GAME_ID);

        writer.runAll();

        verify(repository, never()).save(any());
        verify(repository).deleteByGameId(GAME_ID);
    }

    @Test
    void testFinishedGameIsDeleted() {
        snapshotEvent.fire(SNAPSHOT_EVENT);
        lifecycleEvent.fire(new GameLifecycleEvent.Finished(GAME_ID, SNAPSHOT.details().toGameDetails(), Instant.EPOCH,
                                                            new GameFinishStats(
                                                                    new GameOutcomeStats.NonCoop(GameValidity.VALID,
                                                                                                 Set.of()), Map.of())));

        writer.runAll();

        verify(repository, never()).save(any());
        verify(repository).deleteByGameId(GAME_ID);
    }

    @Test
    void testLaunchedGameIsNotDeleted() {
        lifecycleEvent.fire(new GameLifecycleEvent.Launched(GAME_ID, SNAPSHOT.details().toGameDetails(), Instant.EPOCH,
                                                            new GameLaunchStats("title", new FAFMap.Vault(1, true),
                                                                                GameValidity.VALID,
                                                                                GameVictory.DEMORALIZATION, Set.of(),
                                                                                Set.of())));

        writer.runAll();

        verify(repository, never()).deleteByGameId(GAME_ID);
    }

    @Test
    void testSaveAfterWriteWritesAgain() {
        snapshotEvent.fire(snapshotIn(GameHandlerState.LOBBY));
        writer.runAll();
        snapshotEvent.fire(snapshotIn(GameHandlerState.LIVE));
        writer.runAll();

        savedEntities(2);
    }

    @Test
    void testGamesAreWrittenSeparately() {
        snapshotEvent.fire(SNAPSHOT_EVENT);
        closed(GAME_ID + 1);

        writer.runAll();

        savedEntities(1);
        verify(repository).deleteByGameId(GAME_ID + 1);
    }

    @Test
    void testFailedWriteIsRetried() {
        doThrow(new IllegalStateException("database down")).doNothing().when(repository).save(any());

        snapshotEvent.fire(SNAPSHOT_EVENT);
        writer.runAll();

        savedEntities(2);
        verify(gameMetrics).recordSnapshotWrite("save", false);
        verify(gameMetrics).recordSnapshotWrite("save", true);
    }

    @Test
    void testFailedDeleteIsRetried() {
        doThrow(new IllegalStateException("database down")).doNothing().when(repository).deleteByGameId(GAME_ID);

        closed(GAME_ID);
        writer.runAll();

        verify(repository, times(2)).deleteByGameId(GAME_ID);
        verify(gameMetrics).recordSnapshotWrite("delete", false);
        verify(gameMetrics).recordSnapshotWrite("delete", true);
    }

    @Test
    void testRetryWritesTheLatestChange() {
        AtomicBoolean failed = new AtomicBoolean();
        doAnswer(_ -> {
            if (failed.compareAndSet(false, true)) {
                snapshotEvent.fire(snapshotIn(GameHandlerState.LIVE));
                throw new IllegalStateException("database down");
            }
            return null;
        }).when(repository).save(any());

        snapshotEvent.fire(snapshotIn(GameHandlerState.LOBBY));
        writer.runAll();

        assertThat(savedEntities(2).getLast().getSnapshot().contains("\"LIVE\""), is(true));
    }

    @Test
    void testWriteIsGivenUpAfterTheLastAttempt() {
        doThrow(new IllegalStateException("database down")).when(repository).save(any());

        snapshotEvent.fire(SNAPSHOT_EVENT);
        writer.runAll();
        savedEntities(3);

        // The given up game's next change starts a new task
        snapshotEvent.fire(SNAPSHOT_EVENT);
        writer.runAll();
        savedEntities(6);
    }

    @Test
    void testFailedWriteIsNotRetriedOnceShuttingDown() {
        doThrow(new IllegalStateException("database down")).when(repository).save(any());
        snapshotEvent.fire(SNAPSHOT_EVENT);

        recorder.flushOnShutdown(new ShutdownEvent());

        savedEntities(1);
    }

    @Test
    void testShutdownWritesWaitingSnapshots() {
        doNothing().when(repository).save(any());
        snapshotEvent.fire(SNAPSHOT_EVENT);

        recorder.flushOnShutdown(new ShutdownEvent());

        savedEntities(1);
    }

    @Test
    void testChangeDuringWriteIsWrittenNext() {
        // The game changes while its first snapshot is being written
        AtomicBoolean changed = new AtomicBoolean();
        doAnswer(_ -> {
            if (changed.compareAndSet(false, true)) {
                snapshotEvent.fire(snapshotIn(GameHandlerState.LIVE));
            }
            return null;
        }).when(repository).save(any());

        snapshotEvent.fire(snapshotIn(GameHandlerState.LOBBY));
        writer.runAll();

        List<GameSnapshotEntity> saved = savedEntities(2);
        assertThat(saved.get(0).getSnapshot().contains("\"LOBBY\""), is(true));
        assertThat(saved.get(1).getSnapshot().contains("\"LIVE\""), is(true));
    }

    /// The running task writes the change itself, so it is written even though the executor no longer takes tasks.
    @Test
    void testGameClosedDuringShutdownWhileWritingIsDeleted() {
        doAnswer(_ -> {
            closed(GAME_ID);
            return null;
        }).when(repository).save(any());
        snapshotEvent.fire(SNAPSHOT_EVENT);

        recorder.flushOnShutdown(new ShutdownEvent());

        InOrder inOrder = inOrder(repository);
        inOrder.verify(repository).save(any());
        inOrder.verify(repository).deleteByGameId(GAME_ID);
    }

    @Test
    void testChangesAfterShutdownAreNotRecorded() {
        recorder.flushOnShutdown(new ShutdownEvent());

        snapshotEvent.fire(SNAPSHOT_EVENT);
        closed(GAME_ID);

        verify(repository, never()).save(any());
        verify(repository, never()).deleteByGameId(GAME_ID);
    }

    @Test
    void testLoadAll() {
        Instant recordedAt = Instant.parse("2026-12-16T11:00:00Z");
        when(repository.findAll()).thenReturn(
                List.of(new GameSnapshotEntity(GAME_ID, GameSnapshotRecorder.FORMAT_VERSION,
                                               GameSnapshotSerializationTest.JSON, recordedAt)));

        assertThat(recorder.loadAll(), equalTo(List.of(new GameSnapshotRecorder.Recorded(SNAPSHOT, recordedAt))));
        verify(repository, never()).deleteByGameId(GAME_ID);
    }

    @Test
    void testLoadAllDiscardsSnapshotInOtherFormat() {
        when(repository.findAll()).thenReturn(
                List.of(new GameSnapshotEntity(GAME_ID, GameSnapshotRecorder.FORMAT_VERSION + 1,
                                               GameSnapshotSerializationTest.JSON, Instant.EPOCH)));

        assertThat(recorder.loadAll(), is(empty()));
        verify(repository).deleteByGameId(GAME_ID);
    }

    @Test
    void testLoadAllDiscardsUnreadableSnapshot() {
        when(repository.findAll()).thenReturn(
                List.of(new GameSnapshotEntity(GAME_ID, GameSnapshotRecorder.FORMAT_VERSION, "{\"game_id\": \"x\"}",
                                               Instant.EPOCH)));

        assertThat(recorder.loadAll(), is(empty()));
        verify(repository).deleteByGameId(GAME_ID);
    }

    /// Queues tasks until the test runs them, so it can make changes while a write is waiting.
    static class QueuedExecutorService extends AbstractExecutorService {

        private final List<Runnable> queued = new ArrayList<>();
        private boolean shutdown;

        void runAll() {
            while (!queued.isEmpty()) {
                queued.removeFirst().run();
            }
        }

        @Override
        public void execute(Runnable command) {
            if (shutdown) {
                throw new RejectedExecutionException("Executor has been shut down");
            }
            queued.add(command);
        }

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            List<Runnable> notRun = List.copyOf(queued);
            queued.clear();
            return notRun;
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown && queued.isEmpty();
        }

        /// Runs the queued tasks, as the real executor finishes them before it terminates.
        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            runAll();
            return true;
        }
    }


    static class Producers {

        @Produces
        @Singleton
        QueuedExecutorService queuedExecutorService() {
            return new QueuedExecutorService();
        }

        @Produces
        @Dependent
        @GameSnapshotExecutor
        ExecutorService writer(QueuedExecutorService queuedExecutorService) {
            return queuedExecutorService;
        }

        @Produces
        @Singleton
        ManualInstantSource instantSource() {
            return new ManualInstantSource();
        }
    }
}
