package com.faforever.server.game;

import com.faforever.server.domain.GameSnapshotEntity;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.game.event.GameSnapshotEvent;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.runtime.ShutdownEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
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

/// Records each open game's latest [GameSnapshot], deletes it when the game closes, and reads the snapshots back on
/// startup. Each game has at most one write task, which keeps its writes in order.
@Slf4j
@ApplicationScoped
class GameSnapshotRecorder {

    static final int FORMAT_VERSION = 1;

    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(10);

    private final GameSnapshotRepository gameSnapshotRepository;
    private final JsonMapper jsonMapper;
    private final ExecutorService writerExecutor;
    private final InstantSource instantSource;
    private final MeterRegistry meterRegistry;

    /// A game has an entry exactly while its write task is queued or running.
    private final Map<Integer, PendingWrite> pendingWrites = new ConcurrentHashMap<>();

    private final int writeAttempts;
    private final Duration retryBackoff;

    GameSnapshotRecorder(GameSnapshotRepository gameSnapshotRepository, JsonMapper jsonMapper,
                         @GameSnapshotExecutor ExecutorService writerExecutor, InstantSource instantSource,
                         MeterRegistry meterRegistry,
                         @ConfigProperty(name = "faf.game-snapshot.max-snapshot-write-attempts") int writeAttempts,
                         @ConfigProperty(
                                 name = "faf.game-snapshot.snapshot-write-retry-backoff") Duration retryBackoff) {
        this.gameSnapshotRepository = gameSnapshotRepository;
        this.jsonMapper = jsonMapper;
        this.writerExecutor = writerExecutor;
        this.instantSource = instantSource;
        this.meterRegistry = meterRegistry;
        this.writeAttempts = writeAttempts;
        this.retryBackoff = retryBackoff;
    }

    void onGameSnapshot(@Observes GameSnapshotEvent snapshotEvent) {
        schedule(snapshotEvent.gameId(), new PendingWrite.Save(snapshotEvent.snapshot(), instantSource.instant()));
    }

    void onGameClosed(@Observes GameLifecycleEvent.Closed event) {
        schedule(event.gameId(), new PendingWrite.Delete());
    }

    private void schedule(int gameId, PendingWrite write) {
        if (pendingWrites.put(gameId, write) != null) {
            // The game's task writes this one instead
            return;
        }

        try {
            writerExecutor.execute(() -> {
                MDC.put(MDCInterceptor.GAME_ID, String.valueOf(gameId));
                try {
                    write(gameId);
                } finally {
                    MDC.remove(MDCInterceptor.GAME_ID);
                }
            });
        } catch (RejectedExecutionException _) {
            pendingWrites.remove(gameId, write);
            LOG.info("Not recording game {} after the snapshot writer shut down", gameId);
        }
    }

    private void write(int gameId) {
        PendingWrite write = pendingWrites.get(gameId);
        int attempt = 1;
        while (write != null) {
            if (write(gameId, write) || !awaitRetry(gameId, attempt)) {
                attempt = 1;
                write = pendingWrites.remove(gameId, write) ? null : pendingWrites.get(gameId);
            } else {
                attempt++;
                write = pendingWrites.get(gameId);
            }
        }
    }

    private boolean awaitRetry(int gameId, int failedAttempt) {
        if (failedAttempt >= writeAttempts || writerExecutor.isShutdown()) {
            LOG.error("Giving up writing the snapshot of game {} after {} attempts", gameId, failedAttempt);
            return false;
        }

        try {
            Thread.sleep(retryBackoff.multipliedBy(1L << (failedAttempt - 1)));
            return true;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean write(int gameId, PendingWrite write) {
        String type = switch (write) {
            case PendingWrite.Save _ -> "save";
            case PendingWrite.Delete _ -> "delete";
        };
        boolean success = false;
        try {
            switch (write) {
                case PendingWrite.Save(GameSnapshot snapshot, Instant recordedAt) -> gameSnapshotRepository.save(
                        new GameSnapshotEntity(gameId, FORMAT_VERSION, jsonMapper.writeValueAsString(snapshot),
                                               recordedAt));
                case PendingWrite.Delete _ -> gameSnapshotRepository.deleteByGameId(gameId);
            }
            success = true;
        } catch (RuntimeException e) {
            LOG.warn("Unable to {} game snapshot", type, e);
        } finally {
            meterRegistry.counter("faf.game.snapshot.write", "type", type, "result", success ? "success" : "failure")
                         .increment();
        }
        return success;
    }

    List<Recorded> loadAll() {
        List<Recorded> recorded = new ArrayList<>();
        for (GameSnapshotEntity entity : gameSnapshotRepository.findAll()) {
            int gameId = entity.getGameId();
            MDC.put(MDCInterceptor.GAME_ID, String.valueOf(gameId));
            try {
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
            } finally {
                MDC.remove(MDCInterceptor.GAME_ID);
            }
        }
        return recorded;
    }

    /// Changes to a game without a running task are no longer recorded after this.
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
