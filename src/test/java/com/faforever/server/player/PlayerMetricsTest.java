package com.faforever.server.player;

import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.testutil.ManualInstantSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class PlayerMetricsTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private SimpleMeterRegistry meterRegistry;
    private PlayerMetrics playerMetrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        playerMetrics = new PlayerMetrics(meterRegistry, new ManualInstantSource(NOW));
    }

    private double gauge(String name, String state) {
        return meterRegistry.get(name).tag("state", state).gauge().value();
    }

    private static PlayerRegistry.GameInfoWithFilter dirtyGame(PlayerGameFilter filter) {
        return new PlayerRegistry.GameInfoWithFilter(mock(GameInfo.class), filter);
    }

    @Test
    void testOnlinePlayersGauge() {
        playerMetrics.registerOnlinePlayers(Map.of(1, mock(Player.class), 2, mock(Player.class)));

        assertEquals(2, gauge("faf.players", "online"));
    }

    @Test
    void testSessionGaugesCountOnlineAndExpiredSessions() {
        playerMetrics.registerSessions(
                Map.of(1L, new PlayerRegistry.SessionDetails(1, NOW.plus(Duration.ofMinutes(1))), 2L,
                       new PlayerRegistry.SessionDetails(2, NOW.minus(Duration.ofMinutes(1))), 3L,
                       new PlayerRegistry.SessionDetails(3, NOW.minus(Duration.ofMinutes(2)))));

        assertEquals(3, gauge("faf.sessions", "online"));
        assertEquals(2, gauge("faf.sessions", "expired"));
    }

    @Test
    void testDirtyGameGaugesCountAllAndSelectivelyVisibleGames() {
        playerMetrics.registerDirtyGames(Map.of(1, dirtyGame(PlayerGameFilter.VISIBLE_TO_ALL), 2,
                                                dirtyGame(PlayerGameFilter.VISIBLE_TO_NONE), 3,
                                                dirtyGame((playerId, _) -> playerId == 1)));

        assertEquals(3, gauge("faf.games", "dirty"));
        assertEquals(1, gauge("faf.games", "selective-dirty"));
    }
}
