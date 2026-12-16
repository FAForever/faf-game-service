package com.faforever.server.integration;

import com.faforever.server.domain.DataStores;
import io.quarkus.agroal.DataSource;
import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.data.restrict.Restriction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.hibernate.SessionFactory;
import org.hibernate.query.restriction.JakartaDataRestriction;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/// The scripts run outside any transaction, so the application sees the data as soon as they have run. Each runs as
/// one statement (`allowMultiQueries` in the `%test` profile).
@ApplicationScoped
class TestDatabase {

    private static final String TEST_DATA = "db/integration-test-data.sql";
    private static final String CLEANUP = "db/integration-test-cleanup.sql";

    private final javax.sql.DataSource dataSource;
    private final SessionFactory sessionFactory;
    private final String testData = readScript(TEST_DATA);
    private final String cleanup = readScript(CLEANUP);

    TestDatabase(@DataSource(DataStores.FAF_LOBBY) javax.sql.DataSource dataSource,
                 @PersistenceUnit(DataStores.FAF_LOBBY) SessionFactory sessionFactory) {
        this.dataSource = dataSource;
        this.sessionFactory = sessionFactory;
    }

    void loadTestData() {
        execute(TEST_DATA, testData);
    }

    void cleanUp() {
        execute(CLEANUP, cleanup);
    }

    /// Uses a stateless session, so it always reads the database rather than a cache.
    <T> boolean exists(Class<T> entityClass, Restriction<? super T> restriction) {
        return sessionFactory.fromStatelessSession(session -> {
            CriteriaBuilder builder = session.getCriteriaBuilder();
            CriteriaQuery<T> query = builder.createQuery(entityClass);
            Root<T> root = query.from(entityClass);
            JakartaDataRestriction.applyRestriction(restriction, query, root, builder);
            return session.createSelectionQuery(query).getResultCount() > 0;
        });
    }

    private void execute(String name, String script) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            try {
                statement.execute(script);
            } finally {
                // The cleanup script turns foreign key checks off for its session. Turn them back on even when the
                // script failed halfway, because the connection goes back to the application's pool
                statement.execute("SET FOREIGN_KEY_CHECKS = 1");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Running " + name + " failed", e);
        }
    }

    private static String readScript(String resource) {
        try (InputStream in = TestDatabase.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException(resource + " is not on the test classpath");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read " + resource, e);
        }
    }
}
