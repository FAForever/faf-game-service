package com.faforever.server.game;

import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import io.quarkus.runtime.StartupEvent;
import io.smallrye.reactive.messaging.ChannelRegistry;
import io.smallrye.reactive.messaging.PausableChannel;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.MDC;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;

/// Restores the games [GameSnapshotRecorder] recorded when the service starts. A game whose last recorded change is
/// older than `faf.game-snapshot.max-age` is restored only to be closed, so its players are freed and a launched
/// game's results are recorded.
///
/// The incoming channels in [#PAUSED_CHANNELS] are configured `pausable` and `initially-paused` in `application.yml`,
/// so no message reaches a game, a player or a session before the games are restored. The restore resumes them.
@Slf4j
@ApplicationScoped
class GameSnapshotRestorer {

    static final List<String> PAUSED_CHANNELS = List.of("game-inbound", "gpg-inbound", "player-session-state",
                                                        "game-launch-request", "player-lock-request",
                                                        "rating-updates");

    private final GameSnapshotRecorder snapshotRecorder;
    private final GameRegistry gameRegistry;
    private final PlayerGameStateRegistry playerGameStates;
    private final ChannelRegistry channelRegistry;
    private final InstantSource instantSource;
    private final Duration maxAge;

    GameSnapshotRestorer(GameSnapshotRecorder snapshotRecorder, GameRegistry gameRegistry,
                         PlayerGameStateRegistry playerGameStates, ChannelRegistry channelRegistry,
                         InstantSource instantSource,
                         @ConfigProperty(name = "faf.game-snapshot.max-age") Duration maxAge) {
        this.snapshotRecorder = snapshotRecorder;
        this.gameRegistry = gameRegistry;
        this.playerGameStates = playerGameStates;
        this.channelRegistry = channelRegistry;
        this.instantSource = instantSource;
        this.maxAge = maxAge;
    }

    void restoreOnStart(@Observes @Priority(Interceptor.Priority.LIBRARY_AFTER) StartupEvent event) {
        try {
            restore();
        } finally {
            resumeConsumers();
        }
    }

    void restore() {
        Instant staleBefore = instantSource.instant().minus(maxAge);
        List<GameSnapshotRecorder.Recorded> recordedGames = snapshotRecorder.loadAll();
        int restored = 0;
        for (GameSnapshotRecorder.Recorded recorded : recordedGames) {
            GameSnapshot snapshot = recorded.snapshot();
            MDC.put(MDCInterceptor.GAME_ID, String.valueOf(snapshot.gameId()));
            try {
                GameHandler gameHandler = restore(snapshot);
                restored++;
                if (recorded.recordedAt().isBefore(staleBefore)) {
                    LOG.info("Closing game last changed at {}, longer ago than {}", recorded.recordedAt(), maxAge);
                    gameHandler.closeGame();
                }
            } catch (RuntimeException e) {
                LOG.warn("Unable to restore game", e);
            } finally {
                MDC.remove(MDCInterceptor.GAME_ID);
            }
        }
        LOG.info("Restored {} of {} recorded games", restored, recordedGames.size());
    }

    private GameHandler restore(GameSnapshot snapshot) {
        snapshot.players().forEach(player -> {
            int playerId = player.player().id();
            if (!playerGameStates.tryRestore(playerId, snapshot.gameId())) {
                LOG.warn("Player {} is already in another state, not playing the restored game", playerId);
            }
        });
        return gameRegistry.restore(snapshot);
    }

    private void resumeConsumers() {
        PAUSED_CHANNELS.forEach(channel -> {
            PausableChannel pausableChannel = channelRegistry.getPausable(channel);
            if (pausableChannel == null) {
                throw new IllegalStateException(
                        "Channel %s must be pausable and initially paused in application.yml".formatted(channel));
            }
            pausableChannel.resume();
        });
        LOG.info("Resumed consuming {}", PAUSED_CHANNELS);
    }
}
