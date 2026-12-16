package com.faforever.server.domain;

/// Names of the databases the service connects to.

public final class DataStores {

    /// The FAF database: the name of its datasource, Hibernate persistence unit and Jakarta Data store. The
    /// `'"faf-lobby"'` keys in `application.yml` configure it.
    public static final String FAF_LOBBY = "faf-lobby";

    private DataStores() {
    }
}
