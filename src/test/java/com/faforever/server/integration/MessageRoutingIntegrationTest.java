package com.faforever.server.integration;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/// Checks the exchanges, routing keys and message properties the application publishes with.
@QuarkusTest
@WithTestResource(FafDbMigrationResource.class)
class MessageRoutingIntegrationTest extends IntegrationTestBase {

    @Test
    void clientMessagesArePublishedToTheClientExchange() throws InterruptedException {
        long sessionId = connect(HOST_ID);

        send(ClientMessageCase.hostGame(newRequestId(), "Integration Game"), sessionId, HOST_ID);

        RabbitMQTestClient.Received launch = nextOutboundMessage(forSession(sessionId), "game_launch");
        assertThat(launch.routingKey(), is(OUTBOUND));
        assertThat(launch.contentType(), is("application/json"));
    }

    @Test
    void lockResponseIsRepliedToTheReplyToQueue() throws InterruptedException {
        rabbit.publishToLobby("player.lock.request", lockRequest("lock-1", HOST_ID, "acquire"),
                              RabbitMQTestClient.LOBBY_QUEUE);

        RabbitMQTestClient.Received response = rabbit.lobbyMessages().next(RabbitMQTestClient.LOBBY_QUEUE);
        assertThat(json(response).path("request_id").asString(), is("lock-1"));
    }

    @Test
    void lockResponseWithoutReplyToIsPublishedWithItsOutcome() throws InterruptedException {
        rabbit.publishToLobby("player.lock.request", lockRequest("lock-1", HOST_ID, "acquire"));
        assertThat(json(rabbit.lobbyMessages().next("player.lock.accepted")).path("request_id").asString(),
                   is("lock-1"));

        long sessionId = connect(JOINER_ID);
        host(sessionId, JOINER_ID);
        rabbit.publishToLobby("player.lock.request", lockRequest("lock-2", JOINER_ID, "acquire"));
        assertThat(json(rabbit.lobbyMessages().next("player.lock.rejected")).path("request_id").asString(),
                   is("lock-2"));
    }

    @Test
    void launchResponseIsRepliedPersistently() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        long joinerSessionId = connect(JOINER_ID);

        rabbit.publishToLobby("game.launch.request", launchRequest("launch-1", hostSessionId, joinerSessionId),
                              RabbitMQTestClient.LOBBY_QUEUE);

        RabbitMQTestClient.Received response = rabbit.lobbyMessages().next(RabbitMQTestClient.LOBBY_QUEUE);
        assertThat(json(response).path("request_id").asString(), is("launch-1"));
        assertThat(response.deliveryMode(), is(2));
    }

    @Test
    void launchResponseWithoutReplyToIsPublishedWithItsOutcome() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        long joinerSessionId = connect(JOINER_ID);

        rabbit.publishToLobby("game.launch.request", launchRequest("launch-1", hostSessionId, joinerSessionId));
        RabbitMQTestClient.Received accepted = rabbit.lobbyMessages().next("game.launch.accepted");
        assertThat(json(accepted).path("request_id").asString(), is("launch-1"));

        // Both players are now playing the launched game
        rabbit.publishToLobby("game.launch.request", launchRequest("launch-2", hostSessionId, joinerSessionId));
        RabbitMQTestClient.Received rejected = rabbit.lobbyMessages().next("game.launch.rejected");
        assertThat(json(rejected).path("request_id").asString(), is("launch-2"));
    }

    @Test
    void gameEventsArePublishedToTheLobbyExchange() throws InterruptedException {
        long sessionId = connect(HOST_ID);
        int gameId = hostLobby(sessionId, HOST_ID);

        send(ClientMessageCase.gpg("GameState", "Ended"), sessionId, HOST_ID);

        RabbitMQTestClient.Received failure = rabbit.lobbyMessages()
                                                    .next("game.launch.failure",
                                                          received -> forGame(gameId).test(json(received)));
        assertThat(failure.contentType(), is("application/json"));
    }

    @Test
    void schemaRequestIsRepliedWithEveryCommandSchema() throws InterruptedException {
        rabbit.publishToLobby("schema.request", "{}", RabbitMQTestClient.LOBBY_QUEUE);

        Set<String> inbound = new HashSet<>();
        Set<String> outbound = new HashSet<>();
        for (int i = 0; i < 8; i++) {
            JsonNode schema = json(rabbit.lobbyMessages().next(RabbitMQTestClient.LOBBY_QUEUE));
            assertThat(schema.path("route").asString(), is("game"));
            Set<String> direction = schema.path("direction").asString().equals("inbound") ? inbound : outbound;
            direction.add(schema.path("command").asString());
        }
        assertThat(inbound, is(Set.of("game_host", "game_join", "restore_game_session")));
        assertThat(outbound, is(Set.of("game_info", "game_launch", "game_join_failed", "game_host_failed",
                                       "game_restore_failed")));
    }
}
