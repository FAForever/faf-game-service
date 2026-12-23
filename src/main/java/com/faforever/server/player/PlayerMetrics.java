package com.faforever.server.player;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.InstantSource;
import java.util.Map;
import java.util.Set;

/// The meters of the online players and sessions. The gauges read the [PlayerRegistry]'s maps; the registry only
/// holds them weakly, so the caller must keep a reference to each map it registers.
@ApplicationScoped
class PlayerMetrics {

    private static final Set<PlayerGameFilter> NON_SELECTIVE_FILTERS = Set.of(PlayerGameFilter.VISIBLE_TO_NONE,
                                                                              PlayerGameFilter.VISIBLE_TO_ALL);

    private final MeterRegistry meterRegistry;
    private final InstantSource instantSource;

    PlayerMetrics(MeterRegistry meterRegistry, InstantSource instantSource) {
        this.meterRegistry = meterRegistry;
        this.instantSource = instantSource;
    }

    void registerOnlinePlayers(Map<Integer, Player> players) {
        meterRegistry.gaugeMapSize("faf.players", Tags.of("state", "online"), players);
    }

    void registerSessions(Map<Long, PlayerRegistry.SessionDetails> sessions) {
        meterRegistry.gaugeMapSize("faf.sessions", Tags.of("state", "online"), sessions);
        Gauge.builder("faf.sessions", sessions, sessionMap -> sessionMap.values()
                                                                        .stream()
                                                                        .filter(session -> instantSource.instant()
                                                                                                        .isAfter(
                                                                                                                session.getExpirationTime()))
                                                                        .count())
             .tag("state", "expired")
             .register(meterRegistry);
    }

    /// Registers the games whose listing changed since the last batch was sent to the players.
    void registerDirtyGames(Map<Integer, PlayerRegistry.GameInfoWithFilter> dirtyGames) {
        meterRegistry.gaugeMapSize("faf.games", Tags.of("state", "dirty"), dirtyGames);
        Gauge.builder("faf.games", dirtyGames, gameMap -> gameMap.values()
                                                                 .stream()
                                                                 .filter(game -> !NON_SELECTIVE_FILTERS.contains(
                                                                         game.filter()))
                                                                 .count())
             .tag("state", "selective-dirty")
             .register(meterRegistry);
    }
}
