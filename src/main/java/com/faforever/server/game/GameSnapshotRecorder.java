package com.faforever.server.game;

import com.faforever.server.domain.GameSnapshotEntity;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.runtime.ShutdownEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/// Records the latest [GameSnapshot] each open game fires in the game snapshot database, deletes it when the game's
/// [GameLifecycleEvent.Closed] event fires, and reads the snapshots back when the service starts.
///
/// Snapshots are written in the background, one at a time, so a game's writes reach the database in the order they
/// were recorded. A game's changes that arrive while its previous write is still waiting replace that write, so only
/// the latest snapshot is written.
@Slf4j
@ApplicationScoped
class GameSnapshotRecorder {

    /// The version of the [GameSnapshot] JSON format this release writes and reads.
    static final int FORMAT_VERSION = 1;

    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(10);

    private final GameSnapshotRepository gameSnapshotRepository;
    private final JsonMapper jsonMapper;
    private final ExecutorService writerExecutor;
    private final InstantSource instantSource;
    private final MeterRegistry meterRegistry;

    /// The write each game is waiting for. A game has an entry exactly while a task to write it is queued.
    private final Map<Integer, PendingWrite> pendingWrites = new ConcurrentHashMap<>();

    GameSnapshotRecorder(GameSnapshotRepository gameSnapshotRepository, JsonMapper jsonMapper,
                         @GameSnapshotExecutor ExecutorService writerExecutor, InstantSource instantSource,
                         MeterRegistry meterRegistry) {
        this.gameSnapshotRepository = gameSnapshotRepository;
        this.jsonMapper = jsonMapper;
        this.writerExecutor = writerExecutor;
        this.instantSource = instantSource;
        this.meterRegistry = meterRegistry;
    }

    void onGameSnapshot(@Observes GameSnapshot snapshot) {
        schedule(snapshot.gameId(), new PendingWrite.Save(snapshot, instantSource.instant()));
    }

    /// A closed game is never restored. The deletion replaces a save still waiting for the game.
    void onGameClosed(@Observes GameLifecycleEvent.Closed event) {
        schedule(event.gameId(), new PendingWrite.Delete());
    }

    private void schedule(int gameId, PendingWrite write) {
        if (pendingWrites.put(gameId, write) != null) {
            // The task already queued for the game writes this one instead of the write it replaced
            return;
        }

        try {
            writerExecutor.execute(() -> write(gameId));
        } catch (RejectedExecutionException _) {
            pendingWrites.remove(gameId, write);
            LOG.info("Not recording game {} after the snapshot writer shut down", gameId);
        }
    }

    private void write(int gameId) {
        PendingWrite write = pendingWrites.remove(gameId);
        if (write == null) {
            return;
        }

        String type = switch (write) {
            case PendingWrite.Save _ -> "save";
            case PendingWrite.Delete _ -> "delete";
        };
        boolean success = false;
        try (var _ = MDC.putCloseable(MDCInterceptor.GAME_ID, String.valueOf(gameId))) {
            switch (write) {
                case PendingWrite.Save(GameSnapshot snapshot, Instant recordedAt) -> gameSnapshotRepository.save(
                        new GameSnapshotEntity(gameId, FORMAT_VERSION, jsonMapper.writeValueAsString(snapshot),
                                               recordedAt));
                case PendingWrite.Delete _ -> gameSnapshotRepository.deleteByGameId(gameId);
            }
            success = true;
        } catch (RuntimeException e) {
            // The game's next change records it again
            LOG.warn("Unable to {} game snapshot", type, e);
        } finally {
            meterRegistry.counter("faf.game.snapshot.write", "type", type, "result", success ? "success" : "failure")
                         .increment();
        }
    }

    /// Reads the recorded snapshots. Snapshots in another format, or that can't be read, can't be restored and are
    /// deleted.
    List<Recorded> loadAll() {
        List<Recorded> recorded = new ArrayList<>();
        for (GameSnapshotEntity entity : gameSnapshotRepository.findAll()) {
            int gameId = entity.getGameId();
            try (var _ = MDC.putCloseable(MDCInterceptor.GAME_ID, String.valueOf(gameId))) {
                if (entity.getFormatVersion() != FORMAT_VERSION) {
                    LOG.warn("Discarding game snapshot in format {}, this release reads format {}",
                             entity.getFormatVersion(), FORMAT_VERSION);
                    gameSnapshotRepository.deleteByGameId(gameId);
                    continue;
                }

                try {
                    recorded.add(new Recorded(jsonMapper.readValue(entity.getSnapshot(), GameSnapshot.class),
                                              entity.getRecordedAt()));
                } catch (JacksonException e) {
                    LOG.warn("Discarding unreadable game snapshot", e);
                    gameSnapshotRepository.deleteByGameId(gameId);
                }
            }
        }
        return recorded;
    }

    /// Finishes the writes still waiting before the database connections close. Changes made after this are not
    /// recorded.
    void flushOnShutdown(@Observes @Priority(Interceptor.Priority.PLATFORM_AFTER) ShutdownEvent event) {
        writerExecutor.shutdown();
        try {
            if (!writerExecutor.awaitTermination(SHUTDOWN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                LOG.warn("Shut down with {} game snapshots not written", pendingWrites.size());
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted writing the game snapshots on shutdown");
        }
    }

    /// @param recordedAt when the game's last recorded change happened
    record Recorded(
            GameSnapshot snapshot,
            Instant recordedAt
    ) {}

    private sealed interface PendingWrite {

        record Save(
                GameSnapshot snapshot,
                Instant recordedAt
        ) implements PendingWrite {}

        record Delete() implements PendingWrite {}
    }
}
