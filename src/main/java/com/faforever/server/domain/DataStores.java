package com.faforever.server.domain;

public final class DataStores {

    /// Names the datasource, persistence unit and Jakarta Data store, configured by the `'"faf-lobby"'` keys in
    /// `application.yml`.
    public static final String FAF_LOBBY = "faf-lobby";

    /// The service's own database, whose schema this repository migrates (`src/main/resources/db/game-snapshots`).
    /// Configured by the `'"game-snapshots"'` keys in `application.yml`.
    public static final String GAME_SNAPSHOTS = "game-snapshots";

    private DataStores() {
    }
}
