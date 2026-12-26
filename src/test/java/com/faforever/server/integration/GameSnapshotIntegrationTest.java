package com.faforever.server.integration;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.Optional;

import static com.faforever.server.integration.ClientMessageCase.gpg;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

@QuarkusTest
@WithTestResource(FafDbMigrationResource.class)
class GameSnapshotIntegrationTest extends IntegrationTestBase {

    private static final int SLOTS = 6;

    /// Hosts a lobby, sets its number of slots and waits until the snapshot with those slots is recorded, so the
    /// lobby's earlier changes are recorded too.
    ///
    /// @return the game id
    private int hostRecordedLobby(long hostSessionId) throws InterruptedException {
        int gameId = hostLobby(hostSessionId, HOST_ID);
        send(gpg("GameOption", "Slots", SLOTS), hostSessionId, HOST_ID);
        eventually().until(() -> snapshot(gameId).map(snapshot -> option(snapshot, "Slots")).orElse(""),
                           is(Integer.toString(SLOTS)));
        return gameId;
    }

    /// @return the value of the game option recorded in the snapshot, or an empty string if it isn't recorded
    private static String option(JsonNode snapshot, String key) {
        for (JsonNode option : snapshot.path("settings").path("options")) {
            if (option.path("key").asString("").equalsIgnoreCase(key)) {
                return option.path("value").asString("");
            }
        }
        return "";
    }

    private Optional<JsonNode> snapshot(int gameId) {
        return testDatabase.gameSnapshot(gameId).map(jsonMapper::readTree);
    }

    @Test
    void hostedLobbyIsRecorded() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);

        int gameId = hostRecordedLobby(hostSessionId);

        JsonNode snapshot = snapshot(gameId).orElseThrow();
        assertThat(snapshot.path("game_id").asInt(), is(gameId));
        assertThat(snapshot.path("state").asString(), is("LOBBY"));
        assertThat(snapshot.path("details").path("host").path("id").asInt(), is(HOST_ID));
        JsonNode host = snapshot.path("players").get(0);
        assertThat(host.path("player").path("id").asInt(), is(HOST_ID));
        assertThat(host.path("session_id").asLong(), is(hostSessionId));
        assertThat(host.path("stage").asString(), is("JOINED"));
        JsonNode registeredPlayers = snapshot.path("settings").path("registered_players");
        assertThat(registeredPlayers.size(), is(1));
        assertThat(registeredPlayers.get(0).path("id").asInt(), is(HOST_ID));
        assertThat(registeredPlayers.get(0).path("name").asString(), is(HOST_NAME));
    }

    @Test
    void unknownGameOptionsAreRecorded() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);

        send(gpg("GameOption", "Timeouts", 3), hostSessionId, HOST_ID);

        eventually().until(() -> snapshot(gameId).map(snapshot -> option(snapshot, "Timeouts")).orElse(""),
                           is("3"));
    }

    @Test
    void closedGameIsDeleted() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostRecordedLobby(hostSessionId);

        send(gpg("GameState", "Ended"), hostSessionId, HOST_ID);

        eventually().until(() -> testDatabase.gameSnapshot(gameId).isEmpty());
    }

    @Test
    void restoredLobbyJoinsNewPlayers() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostRecordedLobby(hostSessionId);

        games.restartGame(gameId);

        assertThat(games.gameExists(gameId), is(true));
        assertThat(games.isPlaying(HOST_ID, gameId), is(true));
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        JsonNode connectToJoiner = nextOutbound(forSession(hostSessionId), "ConnectToPeer");
        assertThat(connectToJoiner.path("args").get(1).asInt(), is(JOINER_ID));
    }

    @Test
    void restoredLobbyIsListedWithItsSettings() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostRecordedLobby(hostSessionId);

        games.restartGame(gameId);
        long joinerSessionId = connect(JOINER_ID);

        JsonNode listing = nextGameInfo(forSession(joinerSessionId), gameId);
        assertThat(listing.path("title").asString(), is("Integration Game"));
        assertThat(listing.path("max_players").asInt(), is(SLOTS));
        assertThat(listing.path("state").asString(), is("open"));
    }
}
