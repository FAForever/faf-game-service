package com.faforever.server.integration;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static com.faforever.server.integration.ClientMessageCase.gpg;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

@QuarkusTest
@WithTestResource(FafDbMigrationResource.class)
class ServiceGameRequestHandlerIntegrationTest extends IntegrationTestBase {

    @Test
    void acquireLockLocksThePlayer() throws InterruptedException {
        JsonNode response = requestLock("lock-1", HOST_ID, "acquire");

        assertThat(response.path("request_id").asString(), is("lock-1"));
        assertThat(response.path("state").path("@type").asString(), is("accepted"));
        assertThat(games.isLocked(HOST_ID), is(true));
    }

    @Test
    void acquireLockWhilePlayingIsRejected() throws InterruptedException {
        long sessionId = connect(HOST_ID);
        host(sessionId, HOST_ID);

        JsonNode response = requestLock("lock-1", HOST_ID, "acquire");

        assertThat(response.path("state").path("@type").asString(), is("rejected"));
    }

    @Test
    void releaseLockFreesThePlayer() throws InterruptedException {
        requestLock("lock-1", HOST_ID, "acquire");

        JsonNode response = requestLock("lock-2", HOST_ID, "release");

        assertThat(response.path("state").path("@type").asString(), is("accepted"));
        assertThat(games.isFree(HOST_ID), is(true));
    }

    @Test
    void lockedPlayerCannotHost() throws InterruptedException {
        long sessionId = connect(HOST_ID);
        requestLock("lock-1", HOST_ID, "acquire");

        send(ClientMessageCase.hostGame("host-1", "Integration Game"), sessionId, HOST_ID);

        JsonNode failure = nextOutbound(forSession(sessionId), "game_host_failed");
        assertThat(failure.path("reason").asString(), is("player_not_ready"));
    }

    @Test
    void launchRequestLaunchesEveryPlayer() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        requestLock("lock-1", HOST_ID, "acquire");
        requestLock("lock-2", JOINER_ID, "acquire");

        rabbit.publishToLobby("game.launch.request", launchRequest("launch-1", hostSessionId, joinerSessionId),
                              RabbitMQTestClient.LOBBY_QUEUE);

        JsonNode response = nextReply("launch-1");
        assertThat(response.path("state").path("@type").asString(), is("accepted"));
        int gameId = response.path("state").path("game_id").asInt();

        JsonNode hostLaunch = nextOutbound(forSession(hostSessionId), "game_launch");
        assertThat(hostLaunch.path("uid").asInt(), is(gameId));
        assertThat(hostLaunch.path("init_mode").asInt(), is(1));
        assertThat(hostLaunch.path("game_type").asString(), is("matchmaker"));
        assertThat(hostLaunch.path("rating_type").asString(), is("ladder_1v1"));
        assertThat(hostLaunch.path("mod").asString(), is("ladder1v1"));
        assertThat(hostLaunch.path("mapname").asString(), is(MAP));
        assertThat(hostLaunch.path("map_position").asInt(), is(1));
        assertThat(hostLaunch.path("expected_players").asInt(), is(2));
        assertThat(hostLaunch.path("team").asInt(), is(2));
        assertThat(hostLaunch.path("faction").asString(), is("uef"));
        assertThat(hostLaunch.path("game_options").path("Share").asString(), is("ShareUntilDeath"));

        JsonNode joinerLaunch = nextOutbound(forSession(joinerSessionId), "game_launch");
        assertThat(joinerLaunch.path("uid").asInt(), is(gameId));
        assertThat(joinerLaunch.path("map_position").asInt(), is(2));
        assertThat(joinerLaunch.path("team").asInt(), is(3));
        assertThat(joinerLaunch.path("faction").asString(), is("cybran"));

        assertThat(games.isPlaying(HOST_ID, gameId), is(true));
        assertThat(games.isPlaying(JOINER_ID, gameId), is(true));
    }

    @Test
    void launchRequestRecordsTheRequestedSettings() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        requestLock("lock-1", HOST_ID, "acquire");
        requestLock("lock-2", JOINER_ID, "acquire");

        rabbit.publishToLobby("game.launch.request", launchRequest("launch-1", hostSessionId, joinerSessionId),
                              RabbitMQTestClient.LOBBY_QUEUE);
        int gameId = nextReply("launch-1").path("state").path("game_id").asInt();

        eventually().until(() -> testDatabase.gameSnapshot(gameId)
                                             .map(json -> option(jsonMapper.readTree(json), "Slots"))
                                             .orElse(""), is("2"));
        JsonNode snapshot = jsonMapper.readTree(testDatabase.gameSnapshot(gameId).orElseThrow());
        assertThat(option(snapshot, "Share"), is("SHAREUNTILDEATH"));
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

    @Test
    void launchRequestWithAPlayingPlayerIsRejectedAndConsumesTheLocks() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        host(hostSessionId, HOST_ID);
        requestLock("lock-1", JOINER_ID, "acquire");

        rabbit.publishToLobby("game.launch.request", launchRequest("launch-1", hostSessionId, joinerSessionId),
                              RabbitMQTestClient.LOBBY_QUEUE);

        JsonNode response = nextReply("launch-1");
        assertThat(response.path("state").path("@type").asString(), is("rejected"));
        assertThat(games.isFree(JOINER_ID), is(true));
    }

    @Test
    void playerClosingTheirGameBeforeLaunchCancelsTheServiceGame() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        requestLock("lock-1", HOST_ID, "acquire");
        requestLock("lock-2", JOINER_ID, "acquire");
        rabbit.publishToLobby("game.launch.request", launchRequest("launch-1", hostSessionId, joinerSessionId),
                              RabbitMQTestClient.LOBBY_QUEUE);
        int gameId = nextReply("launch-1").path("state").path("game_id").asInt();
        nextOutbound(forSession(hostSessionId), "game_launch");
        nextOutbound(forSession(joinerSessionId), "game_launch");

        send(gpg("GameState", "Ended"), joinerSessionId, JOINER_ID);

        JsonNode failure = nextLobbyMessage("game.launch.failure", forGame(gameId));
        assertThat(failure.path("failed_player_ids").size(), is(1));
        assertThat(failure.path("failed_player_ids").get(0).asInt(), is(JOINER_ID));
        assertThat(games.gameExists(gameId), is(false));
        assertThat(games.isFree(HOST_ID), is(true));
    }

    private JsonNode requestLock(String requestId, int playerId, String action) throws InterruptedException {
        rabbit.publishToLobby("player.lock.request", lockRequest(requestId, playerId, action),
                              RabbitMQTestClient.LOBBY_QUEUE);
        return nextReply(requestId);
    }

    private JsonNode nextReply(String requestId) throws InterruptedException {
        return nextLobbyMessage(RabbitMQTestClient.LOBBY_QUEUE,
                                message -> message.path("request_id").asString("").equals(requestId));
    }
}
