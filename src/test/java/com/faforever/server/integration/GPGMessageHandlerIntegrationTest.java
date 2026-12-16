package com.faforever.server.integration;

import com.faforever.server.domain.GameEntity;
import com.faforever.server.domain.GameOutcome;
import com.faforever.server.domain.GamePlayerStatsEntity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.domain._GameEntity;
import com.faforever.server.domain._GamePlayerStatsEntity;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.data.restrict.Restrict;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static com.faforever.server.integration.ClientMessageCase.gpg;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

@QuarkusTest
@WithTestResource(FafDbMigrationResource.class)
class GPGMessageHandlerIntegrationTest extends IntegrationTestBase {

    @Test
    void iceMessagesAreForwardedToTheReceiver() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);

        send(gpg("IceMsg", HOST_ID, "{\"type\":\"offer\"}"), joinerSessionId, JOINER_ID);

        JsonNode iceMessage = nextOutbound(forSession(hostSessionId), "IceMsg");
        assertThat(iceMessage.path("args").get(0).asInt(), is(JOINER_ID));
        assertThat(iceMessage.path("args").get(1).asString(), is("{\"type\":\"offer\"}"));
    }

    @Test
    void launchedGameIsRecordedAndListedAsPlaying() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        setUpTwoPlayerGame(hostSessionId);

        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);

        nextLobbyMessage("game.launch.success", forGame(gameId));
        assertThat(testDatabase.exists(GameEntity.class, Restrict.all(
                _GameEntity.id.equalTo(gameId),
                _GameEntity.hostId.equalTo(HOST_ID),
                _GameEntity.mapVersionId.equalTo(MAP_VERSION_ID),
                _GameEntity.featuredModId.equalTo(FAF_FEATURED_MOD_ID),
                _GameEntity.victory.equalTo(GameVictory.DEMORALIZATION),
                _GameEntity.endDateTime.isNull())), is(true));
        assertThat(testDatabase.exists(GamePlayerStatsEntity.class, Restrict.all(
                _GamePlayerStatsEntity.playerId.equalTo(HOST_ID),
                _GamePlayerStatsEntity.slotIndex.equalTo(1),
                _GamePlayerStatsEntity.teamIndex.equalTo(2))), is(true));
        assertThat(testDatabase.exists(GamePlayerStatsEntity.class, Restrict.all(
                _GamePlayerStatsEntity.playerId.equalTo(JOINER_ID),
                _GamePlayerStatsEntity.slotIndex.equalTo(2),
                _GamePlayerStatsEntity.teamIndex.equalTo(3))), is(true));

        playerRegistry.sendDirtyGames();
        JsonNode listing = nextGameInfo(forAll(), gameId);
        assertThat(listing.path("state").asString(), is("playing"));
        assertThat(listing.path("num_players").asInt(), is(2));
    }

    @Test
    void finishedGameRecordsTheResults() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        setUpTwoPlayerGame(hostSessionId);
        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);
        nextLobbyMessage("game.launch.success", forGame(gameId));

        // Every player reports the result of every army: the host's army 1 won, the joiner's army 2 lost
        for (long sessionId : new long[]{hostSessionId, joinerSessionId}) {
            int playerId = sessionId == hostSessionId ? HOST_ID : JOINER_ID;
            send(gpg("GameResult", 1, "victory 10"), sessionId, playerId);
            send(gpg("GameResult", 2, "defeat -1"), sessionId, playerId);
        }
        send(gpg("GameState", "Ended"), hostSessionId, HOST_ID);
        send(gpg("GameState", "Ended"), joinerSessionId, JOINER_ID);

        JsonNode results = nextLobbyMessage("success.gameResults.create", forGame(gameId));
        assertThat(results.path("rating_type").asString(), is("global"));
        assertThat(games.gameExists(gameId), is(false));
        assertThat(games.isFree(HOST_ID), is(true));
        assertThat(games.isFree(JOINER_ID), is(true));
        assertThat(testDatabase.exists(GameEntity.class, Restrict.all(
                _GameEntity.id.equalTo(gameId),
                _GameEntity.endDateTime.notNull())), is(true));
        assertThat(testDatabase.exists(GamePlayerStatsEntity.class, Restrict.all(
                _GamePlayerStatsEntity.playerId.equalTo(HOST_ID),
                _GamePlayerStatsEntity.outcome.equalTo(GameOutcome.VICTORY),
                _GamePlayerStatsEntity.score.equalTo(10))), is(true));
        assertThat(testDatabase.exists(GamePlayerStatsEntity.class, Restrict.all(
                _GamePlayerStatsEntity.playerId.equalTo(JOINER_ID),
                _GamePlayerStatsEntity.outcome.equalTo(GameOutcome.DEFEAT),
                _GamePlayerStatsEntity.score.equalTo(-1))), is(true));
    }

    @Test
    void hostLeavingTheLobbyCancelsTheGame() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);

        send(gpg("GameState", "Ended"), hostSessionId, HOST_ID);

        JsonNode disconnect = nextOutbound(forSession(joinerSessionId), "DisconnectFromPeer");
        assertThat(disconnect.path("args").get(0).asInt(), is(HOST_ID));
        nextLobbyMessage("game.launch.failure", forGame(gameId));
        assertThat(games.gameExists(gameId), is(false));
        assertThat(games.isFree(JOINER_ID), is(true));
        assertThat(testDatabase.exists(GameEntity.class, _GameEntity.id.equalTo(gameId)), is(false));
    }
}
