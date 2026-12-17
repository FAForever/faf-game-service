package com.faforever.server.integration;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/// The application starts with a game already recorded. It declares its own test resource, so Quarkus starts again for
/// this class alone.
@QuarkusTest
@WithTestResource(FafDbMigrationResource.class)
@WithTestResource(RecordedGameSnapshotResource.class)
class GameSnapshotStartupIntegrationTest extends IntegrationTestBase {

    @Test
    void recordedGameIsRestoredAtStartup() throws InterruptedException {
        int gameId = RecordedGameSnapshotResource.GAME_ID;
        assertThat(games.gameExists(gameId), is(true));
        assertThat(games.isPlaying(HOST_ID, gameId), is(true));

        // Listing the game for a new session goes through the lobby-outbound emitter
        long joinerSessionId = connect(JOINER_ID);

        JsonNode listing = nextGameInfo(forSession(joinerSessionId), gameId);
        assertThat(listing.path("title").asString(), is(RecordedGameSnapshotResource.TITLE));
        assertThat(listing.path("state").asString(), is("open"));
    }
}
