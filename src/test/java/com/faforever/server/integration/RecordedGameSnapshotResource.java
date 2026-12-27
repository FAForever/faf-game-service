package com.faforever.server.integration;

import com.faforever.server.domain.DataStores;
import com.faforever.server.game.GameTestAccess;
import io.quarkus.test.common.DevServicesContext;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.flywaydb.core.Flyway;
import org.jspecify.annotations.Nullable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;

/// Records a game snapshot in the Dev Services game snapshot database before the application starts, so the test can
/// check the game is restored at startup. It applies the application's own migrations first, which the application then
/// finds already applied.
public class RecordedGameSnapshotResource implements QuarkusTestResourceLifecycleManager,
        DevServicesContext.ContextAware {

    static final int GAME_ID = 900_000;
    static final String TITLE = "Restored Game";

    private static final String DATASOURCE_PREFIX = "quarkus.datasource.\"%s\".".formatted(DataStores.GAME_SNAPSHOTS);

    /// A lobby the host of `integration-test-data.sql` (player 100) hosted.
    private static final String SNAPSHOT = """
                                           {
                                             "game_id": %d,
                                             "state": "LOBBY",
                                             "hosted_at": "2026-12-16T10:00:00Z",
                                             "launched_at": null,
                                             "details": {
                                               "friends_only": false,
                                               "visibility_player_ids": [],
                                               "password": null,
                                               "leaderboard": {"id": 1, "technical_name": "global"},
                                               "game_type": "custom",
                                               "featured_mod": {"id": 0, "technical_name": "faf"},
                                               "host": {"id": 100, "name": "host"},
                                               "rating_range": {"enforce": false, "min": null, "max": null}
                                             },
                                             "players": [
                                               {"player": {"id": 100, "name": "host"}, "session_id": 1, "stage": "JOINED"}
                                             ],
                                             "settings": {
                                               "title": "%s",
                                               "map_folder_name": "test_map.v0001",
                                               "num_slots": 2,
                                               "options": [],
                                               "slot_options": [],
                                               "registered_players": [{"id": 100, "name": "host"}],
                                               "sim_mods": []
                                             },
                                             "results": {
                                               "desyncs": 0,
                                               "desync_reporters": [],
                                               "reported_operations": [],
                                               "reported_results": [],
                                               "reported_stats": [],
                                               "rating_enforced": false
                                             },
                                             "peer_connections": []
                                           }
                                           """.formatted(GAME_ID, TITLE);

    private @Nullable DevServicesContext devServicesContext;

    @Override
    public void setIntegrationTestContext(DevServicesContext context) {
        devServicesContext = context;
    }

    @Override
    public Map<String, String> start() {
        if (devServicesContext == null) {
            throw new IllegalStateException("No Dev Services context, the snapshot needs the Dev Services database");
        }
        Map<String, String> properties = devServicesContext.devServicesProperties();
        String url = requireProperty(properties, DATASOURCE_PREFIX + "jdbc.url");
        String username = requireProperty(properties, DATASOURCE_PREFIX + "username");
        String password = requireProperty(properties, DATASOURCE_PREFIX + "password");

        Flyway.configure().dataSource(url, username, password).locations("classpath:db/game-snapshots").load()
              .migrate();
        try (Connection connection = DriverManager.getConnection(url, username, password);
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO game_snapshot (game_id, format_version, snapshot, recorded_at) " +
                     "VALUES (?, " + GameTestAccess.SNAPSHOT_FORMAT_VERSION + ", CAST(? AS jsonb), now())")) {
            statement.setInt(1, GAME_ID);
            statement.setString(2, SNAPSHOT);
            statement.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Recording the game snapshot failed", e);
        }
        return Map.of();
    }

    @Override
    public void stop() {
        // Dev Services owns the database, and the test cleanup deletes the snapshots
    }

    private static String requireProperty(Map<String, String> properties, String key) {
        String value = properties.get(key);
        if (value == null) {
            throw new IllegalStateException("Dev Services did not provide %s (provided: %s)".formatted(key,
                                                                                                       properties.keySet()));
        }
        return value;
    }
}
