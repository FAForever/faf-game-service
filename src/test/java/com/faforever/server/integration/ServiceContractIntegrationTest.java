package com.faforever.server.integration;

import com.faforever.server.player.dto.LeaderboardRating;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Set;

import static com.faforever.server.integration.ClientMessageCase.gpg;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/// Pins the JSON the other services receive, as published through the broker. A failure here means another service
/// would see the change.
@QuarkusTest
@WithTestResource(FafDbMigrationResource.class)
class ServiceContractIntegrationTest extends IntegrationTestBase {

    @Test
    void playerLockResponse() throws InterruptedException, JSONException {
        rabbit.publishToLobby("player.lock.request", lockRequest("lock-1", HOST_ID, "acquire"),
                              RabbitMQTestClient.LOBBY_QUEUE);

        JSONAssert.assertEquals("""
                                {"request_id": "lock-1", "state": {"@type": "accepted"}}
                                """, rabbit.lobbyMessages().next(RabbitMQTestClient.LOBBY_QUEUE).body(),
                                JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void gameLaunchResponse() throws InterruptedException, JSONException {
        long hostSessionId = connect(HOST_ID);
        long joinerSessionId = connect(JOINER_ID);

        rabbit.publishToLobby("game.launch.request", launchRequest("launch-1", hostSessionId, joinerSessionId),
                              RabbitMQTestClient.LOBBY_QUEUE);

        String response = rabbit.lobbyMessages().next(RabbitMQTestClient.LOBBY_QUEUE).body();
        int gameId = jsonMapper.readTree(response).path("state").path("game_id").asInt();
        JSONAssert.assertEquals("""
                                {"request_id": "launch-1", "state": {"@type": "accepted", "game_id": %d}}
                                """.formatted(gameId), response, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void gameLaunchSuccessAndGameResults() throws InterruptedException, JSONException {
        long hostSessionId = connect(HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        rabbit.publishToLobby("game.launch.request", launchRequest("launch-1", hostSessionId, joinerSessionId),
                              RabbitMQTestClient.LOBBY_QUEUE);
        int gameId = json(rabbit.lobbyMessages().next(RabbitMQTestClient.LOBBY_QUEUE)).path("state")
                                                                                      .path("game_id")
                                                                                      .asInt();
        nextOutbound(forSession(hostSessionId), "game_launch");
        nextOutbound(forSession(joinerSessionId), "game_launch");
        send(gpg("GameState", "Lobby"), hostSessionId, HOST_ID);
        nextOutbound(forSession(hostSessionId), "HostGame");

        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);

        JSONAssert.assertEquals("""
                                {"@type": "success", "game_id": %d}
                                """.formatted(gameId), lobbyBody("game.launch.success", gameId),
                                JSONCompareMode.NON_EXTENSIBLE);

        send(gpg("GameState", "Ended"), hostSessionId, HOST_ID);
        send(gpg("GameState", "Ended"), joinerSessionId, JOINER_ID);

        JSONAssert.assertEquals("""
                                {"game_id": %d, "rating_type": "ladder_1v1"}
                                """.formatted(gameId), lobbyBody("success.gameResults.create", gameId),
                                JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void achievementUpdate() throws InterruptedException, JSONException {
        playGameWithStats();

        JSONAssert.assertEquals("""
                                {"playerId": %d, "achievementId": "c6e6039f-c543-424e-ab5f-b34df1336e81",
                                 "operation": "INCREMENT", "steps": 1}
                                """.formatted(HOST_ID),
                                playerBody("request.achievement.update", HOST_ID, "achievementId",
                                           "c6e6039f-c543-424e-ab5f-b34df1336e81"),
                                JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void eventUpdate() throws InterruptedException, JSONException {
        playGameWithStats();

        JSONAssert.assertEquals("""
                                {"playerId": %d, "eventId": "1b900d26-90d2-43d0-a64e-ed90b74c3704", "count": 1}
                                """.formatted(HOST_ID),
                                playerBody("request.event.update", HOST_ID, "eventId",
                                           "1b900d26-90d2-43d0-a64e-ed90b74c3704"),
                                JSONCompareMode.NON_EXTENSIBLE);
    }

    /// Plays a valid two player game the host wins as UEF, reporting the game stats achievements are computed from.
    private void playGameWithStats() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        setUpTwoPlayerGame(hostSessionId);
        // Only valid games count for achievements
        Map.of("Share", "FullShare", "AIReplacement", "Off", "FogOfWar", "explored", "CheatsEnabled", "false",
               "GameSpeed", "normal", "PrebuiltUnits", "Off", "NoRushOption", "Off", "RestrictedCategories", 0,
               "TeamLock", "locked", "Unranked", "No")
           .forEach((key, value) -> send(gpg("GameOption", key, value), hostSessionId, HOST_ID));
        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);
        nextLobbyMessage("game.launch.success", forGame(gameId));

        // The game sends this when an ACU dies, so the game counts even though it ends at once
        send(gpg("EnforceRating"), hostSessionId, HOST_ID);
        send(gpg("GameResult", 1, "victory 10"), hostSessionId, HOST_ID);
        send(gpg("GameResult", 2, "defeat -1"), hostSessionId, HOST_ID);
        send(gpg("JsonStats", """
                              {"stats": [%s, %s]}
                              """.formatted(humanArmyStats(HOST_NAME), humanArmyStats(JOINER_NAME))), hostSessionId,
             HOST_ID);
        send(gpg("GameState", "Ended"), hostSessionId, HOST_ID);
        send(gpg("GameState", "Ended"), joinerSessionId, JOINER_ID);
    }

    private static String humanArmyStats(String name) {
        return """
               {"name": "%s", "type": "Human", "faction": 1, "general": {"score": 10, "lastupdatetick": 100},
                "units": {}, "resources": {}}
               """.formatted(name);
    }

    private String playerBody(String routingKey, int playerId, String idField, String id)
            throws InterruptedException {
        return rabbit.lobbyMessages().next(routingKey, received -> {
            JsonNode message = json(received);
            return message.path("playerId").asInt() == playerId && message.path(idField).asString().equals(id);
        }).body();
    }

    @Test
    void gameLaunchFailure() throws InterruptedException, JSONException {
        long sessionId = connect(HOST_ID);
        int gameId = hostLobby(sessionId, HOST_ID);

        send(gpg("GameState", "Ended"), sessionId, HOST_ID);

        JSONAssert.assertEquals("""
                                {"@type": "failure", "game_id": %d, "failed_player_ids": []}
                                """.formatted(gameId), lobbyBody("game.launch.failure", gameId),
                                JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void ratingUpdateFromRatingServiceIsAccepted() {
        connect(HOST_ID);

        rabbit.publishToLobby("success.rating.update", """
                                                       {
                                                           "game_id": 1,
                                                           "player_id": %d,
                                                           "rating_type": "global",
                                                           "new_rating_mean": 1600.0,
                                                           "new_rating_deviation": 90.0,
                                                           "old_rating_mean": 1500.0,
                                                           "old_rating_deviation": 100.0,
                                                           "outcome": "VICTORY"
                                                       }
                                                       """.formatted(HOST_ID));

        eventually().until(() -> {
            LeaderboardRating rating = playerRegistry.rating(HOST_ID, 1);
            return rating != null && rating.mean() == 1600;
        });
    }

    @Test
    void schemaDetails() throws InterruptedException {
        rabbit.publishToLobby("schema.request", "{}", RabbitMQTestClient.LOBBY_QUEUE);

        JsonNode details = json(rabbit.lobbyMessages().next(RabbitMQTestClient.LOBBY_QUEUE));
        assertThat(Set.copyOf(details.propertyNames()), is(Set.of("command", "direction", "schema", "route")));
        assertThat(details.path("schema").isObject(), is(true));
    }

    private String lobbyBody(String routingKey, int gameId) throws InterruptedException {
        return rabbit.lobbyMessages().next(routingKey, received -> forGame(gameId).test(json(received))).body();
    }
}
