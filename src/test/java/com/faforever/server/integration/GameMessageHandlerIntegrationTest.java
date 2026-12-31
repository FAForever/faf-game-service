package com.faforever.server.integration;

import com.faforever.server.domain.GameJoinLogEntity;
import com.faforever.server.domain._GameJoinLogEntity;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.data.restrict.Restrict;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static com.faforever.server.integration.ClientMessageCase.gpg;
import static com.faforever.server.integration.ClientMessageCase.hostGame;
import static com.faforever.server.integration.ClientMessageCase.joinGame;
import static com.faforever.server.integration.ClientMessageCase.restoreGameSession;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.is;

@QuarkusTest
@WithTestResource(FafDbMigrationResource.class)
class GameMessageHandlerIntegrationTest extends IntegrationTestBase {

    @Test
    void hostGameLaunchesTheHost() throws InterruptedException {
        long sessionId = connect(HOST_ID);

        send(hostGame("host-1", "Integration Game"), sessionId, HOST_ID);

        JsonNode launch = nextOutbound(forSession(sessionId), "game_launch");
        int gameId = launch.path("uid").asInt();
        assertThat(gameId, greaterThan(0));
        assertThat(launch.path("name").asString(), is("Integration Game"));
        assertThat(launch.path("mod").asString(), is("faf"));
        assertThat(launch.path("init_mode").asInt(), is(0));
        assertThat(launch.path("game_type").asString(), is("custom"));
        assertThat(launch.path("rating_type").asString(), is("global"));
        assertThat(launch.path("mapname").asString(), is(MAP));
        assertThat(games.isPlaying(HOST_ID, gameId), is(true));
    }

    @Test
    void hostGameWithBlankTitleFails() throws InterruptedException {
        long sessionId = connect(HOST_ID);

        send(hostGame("host-1", " "), sessionId, HOST_ID);

        JsonNode failure = nextOutbound(forSession(sessionId), "game_host_failed");
        assertThat(failure.path("request_id").asString(), is("host-1"));
        assertThat(failure.path("reason").asString(), is("title_empty"));
        assertThat(games.isFree(HOST_ID), is(true));
    }

    @Test
    void hostGameWhilePlayingFails() throws InterruptedException {
        long sessionId = connect(HOST_ID);
        host(sessionId, HOST_ID);

        send(hostGame("host-2", "Second Game"), sessionId, HOST_ID);

        JsonNode failure = nextOutbound(forSession(sessionId), "game_host_failed");
        assertThat(failure.path("request_id").asString(), is("host-2"));
        assertThat(failure.path("reason").asString(), is("player_not_ready"));
    }

    @Test
    void joinGameConnectsTheJoinerToTheHost() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);

        send(joinGame("join-1", gameId, null), joinerSessionId, JOINER_ID);

        JsonNode launch = nextOutbound(forSession(joinerSessionId), "game_launch");
        assertThat(launch.path("uid").asInt(), is(gameId));
        assertThat(games.isPlaying(JOINER_ID, gameId), is(true));
        assertThat(testDatabase.exists(GameJoinLogEntity.class, Restrict.all(
                _GameJoinLogEntity.playerId.equalTo(JOINER_ID),
                _GameJoinLogEntity.gameId.equalTo(gameId))), is(true));

        send(gpg("GameState", "Lobby"), joinerSessionId, JOINER_ID);

        JsonNode joinGame = nextOutbound(forSession(joinerSessionId), "JoinGame");
        assertThat(joinGame.path("target").asString(), is("game"));
        assertThat(joinGame.path("args").get(0).asString(), is(HOST_NAME));
        assertThat(joinGame.path("args").get(1).asInt(), is(HOST_ID));

        JsonNode connectToPeer = nextOutbound(forSession(hostSessionId), "ConnectToPeer");
        assertThat(connectToPeer.path("args").get(0).asString(), is(JOINER_NAME));
        assertThat(connectToPeer.path("args").get(1).asInt(), is(JOINER_ID));
        assertThat(connectToPeer.path("args").get(2).asBoolean(), is(true));
    }

    @Test
    void joinGameWithWrongPasswordFails() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        send(hostGame("host-1", "Private Game", MAP, "secret"), hostSessionId, HOST_ID);
        int gameId = nextOutbound(forSession(hostSessionId), "game_launch").path("uid").asInt();
        send(gpg("GameState", "Lobby"), hostSessionId, HOST_ID);
        nextOutbound(forSession(hostSessionId), "HostGame");
        long joinerSessionId = connect(JOINER_ID);

        send(joinGame("join-1", gameId, "wrong"), joinerSessionId, JOINER_ID);

        JsonNode failure = nextOutbound(forSession(joinerSessionId), "game_join_failed");
        assertThat(failure.path("request_id").asString(), is("join-1"));
        assertThat(failure.path("reason").asString(), is("bad_password"));
        assertThat(failure.path("uid").asInt(), is(gameId));
        assertThat(games.isFree(JOINER_ID), is(true));
    }

    @Test
    void joinGameByFoeOfHostFails() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long foeSessionId = connect(FOE_ID);

        send(joinGame("join-1", gameId, null), foeSessionId, FOE_ID);

        JsonNode failure = nextOutbound(forSession(foeSessionId), "game_join_failed");
        assertThat(failure.path("reason").asString(), is("not_eligible"));
    }

    @Test
    void joinGameNotInLobbyFails() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = host(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);

        send(joinGame("join-1", gameId, null), joinerSessionId, JOINER_ID);

        JsonNode failure = nextOutbound(forSession(joinerSessionId), "game_join_failed");
        assertThat(failure.path("reason").asString(), is("game_not_ready"));
    }

    @Test
    void joinUnknownGameFails() throws InterruptedException {
        long joinerSessionId = connect(JOINER_ID);

        send(joinGame("join-1", Integer.MAX_VALUE, null), joinerSessionId, JOINER_ID);

        JsonNode failure = nextOutbound(forSession(joinerSessionId), "game_join_failed");
        assertThat(failure.path("reason").asString(), is("host_left_game"));
        assertThat(testDatabase.exists(GameJoinLogEntity.class, Restrict.all(
                _GameJoinLogEntity.playerId.equalTo(JOINER_ID),
                _GameJoinLogEntity.gameId.equalTo(Integer.MAX_VALUE))), is(true));
    }

    @Test
    void restoreGameSessionReconnectsThePlayerFromANewSession() throws InterruptedException {
        long oldSessionId = connect(HOST_ID);
        int gameId = hostLobby(oldSessionId, HOST_ID);
        disconnect(oldSessionId, HOST_ID);
        assertThat(games.isPlaying(HOST_ID, gameId), is(true));
        long newSessionId = connect(HOST_ID);

        send(restoreGameSession("restore-1", gameId), newSessionId, HOST_ID);

        eventually().until(() -> games.isPlaying(HOST_ID, gameId));
        // The game sends to the new session from now on
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        JsonNode connectToPeer = nextOutbound(forSession(newSessionId), "ConnectToPeer");
        assertThat(connectToPeer.path("args").get(1).asInt(), is(JOINER_ID));
    }

    @Test
    void joiningLobbyAgainFromNewSessionReplacesTheDisconnectedPlayer() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long oldSessionId = connect(JOINER_ID);
        join(oldSessionId, JOINER_ID, gameId);
        disconnect(oldSessionId, JOINER_ID);
        long newSessionId = connect(JOINER_ID);

        send(joinGame("join-2", gameId, null), newSessionId, JOINER_ID);

        JsonNode disconnectFromPeer = nextOutbound(forSession(hostSessionId), "DisconnectFromPeer");
        assertThat(disconnectFromPeer.path("args").get(0).asInt(), is(JOINER_ID));
        nextOutbound(forSession(newSessionId), "game_launch");
        assertThat(games.isPlaying(JOINER_ID, gameId), is(true));
    }

    @Test
    void hostingFromNewSessionLeavesTheLobbyTheOldSessionWasIn() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long oldSessionId = connect(JOINER_ID);
        join(oldSessionId, JOINER_ID, gameId);
        disconnect(oldSessionId, JOINER_ID);
        long newSessionId = connect(JOINER_ID);

        send(hostGame("host-2", "Second Game"), newSessionId, JOINER_ID);

        JsonNode disconnectFromPeer = nextOutbound(forSession(hostSessionId), "DisconnectFromPeer");
        assertThat(disconnectFromPeer.path("args").get(0).asInt(), is(JOINER_ID));
        int newGameId = nextOutbound(forSession(newSessionId), "game_launch").path("uid").asInt();
        assertThat(games.isPlaying(JOINER_ID, newGameId), is(true));
    }

    @Test
    void restoreUnknownGameFails() throws InterruptedException {
        long sessionId = connect(HOST_ID);

        send(restoreGameSession("restore-1", Integer.MAX_VALUE), sessionId, HOST_ID);

        JsonNode failure = nextOutbound(forSession(sessionId), "game_restore_failed");
        assertThat(failure.path("request_id").asString(), is("restore-1"));
        assertThat(failure.path("reason").asString(), is("game_not_found"));
        assertThat(failure.path("uid").asInt(), is(Integer.MAX_VALUE));
        assertThat(games.isFree(HOST_ID), is(true));
    }

    @Test
    void restoreGameThePlayerIsNotPartOfFails() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);

        send(restoreGameSession("restore-1", gameId), joinerSessionId, JOINER_ID);

        JsonNode failure = nextOutbound(forSession(joinerSessionId), "game_restore_failed");
        assertThat(failure.path("reason").asString(), is("not_in_game"));
        assertThat(failure.path("uid").asInt(), is(gameId));
        assertThat(games.isFree(JOINER_ID), is(true));
    }
}
