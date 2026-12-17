package com.faforever.server.domain;

/// Names of the databases the service connects to.

public final class DataStores {

    /// The FAF database: the name of its datasource, Hibernate persistence unit and Jakarta Data store. The
    /// `'"faf-lobby"'` keys in `application.yml` configure it.
    public static final String FAF_LOBBY = "faf-lobby";

    /// The service's own PostgreSQL database for the snapshots of open games, whose schema this repository migrates
    /// with Flyway (`src/main/resources/db/game-snapshots`). The `'"game-snapshots"'` keys in `application.yml`
    /// configure it.
    public static final String GAME_SNAPSHOTS = "game-snapshots";

    private DataStores() {
    }
}
