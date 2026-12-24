package com.faforever.server.integration;

import com.faforever.server.domain.CoopLeaderboardEntity;
import com.faforever.server.domain.GameDesyncEntity;
import com.faforever.server.domain.GameEntity;
import com.faforever.server.domain.GameOutcome;
import com.faforever.server.domain.GamePlayerStatsEntity;
import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.domain.ModStatsEntity;
import com.faforever.server.domain.TeamkillEntity;
import com.faforever.server.domain._CoopLeaderboardEntity;
import com.faforever.server.domain._GameDesyncEntity;
import com.faforever.server.domain._GameEntity;
import com.faforever.server.domain._GamePlayerStatsEntity;
import com.faforever.server.domain._ModStatsEntity;
import com.faforever.server.domain._TeamkillEntity;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.data.restrict.Restrict;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.LocalTime;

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
    void teamkillIsRecorded() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        setUpTwoPlayerGame(hostSessionId);
        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);
        nextLobbyMessage("game.launch.success", forGame(gameId));

        // Every player's game reports the teamkill
        for (long sessionId : new long[]{hostSessionId, joinerSessionId}) {
            int playerId = sessionId == hostSessionId ? HOST_ID : JOINER_ID;
            send(gpg("TeamkillHappened", 300, String.valueOf(JOINER_ID), JOINER_NAME, String.valueOf(HOST_ID),
                     HOST_NAME), sessionId, playerId);
        }

        eventually().until(() -> testDatabase.exists(TeamkillEntity.class, Restrict.all(
                _TeamkillEntity.gameId.equalTo(gameId),
                _TeamkillEntity.teamkillerId.equalTo(HOST_ID),
                _TeamkillEntity.victimId.equalTo(JOINER_ID),
                _TeamkillEntity.gameTime.equalTo(300))));
    }

    @Test
    void desyncIsRecorded() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        setUpTwoPlayerGame(hostSessionId);
        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);
        nextLobbyMessage("game.launch.success", forGame(gameId));

        // The game keeps reporting the desync
        send(gpg("Desync", 10, 1, "hash1", "hash2"), hostSessionId, HOST_ID);
        send(gpg("Desync", 11, 1, "hash1", "hash2"), hostSessionId, HOST_ID);

        eventually().until(() -> testDatabase.exists(GameDesyncEntity.class, Restrict.all(
                _GameDesyncEntity.id_gameId.equalTo(gameId),
                _GameDesyncEntity.id_playerId.equalTo(HOST_ID),
                _GameDesyncEntity.gameTime.notNull())));
    }

    /// A title longer than the database column must not stop the game from being recorded.
    @Test
    void longTitleIsTruncatedWhenTheGameIsRecorded() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        setUpTwoPlayerGame(hostSessionId);
        send(gpg("GameOption", "Title", "t".repeat(200)), hostSessionId, HOST_ID);

        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);

        nextLobbyMessage("game.launch.success", forGame(gameId));
        assertThat(testDatabase.exists(GameEntity.class, Restrict.all(
                _GameEntity.id.equalTo(gameId),
                _GameEntity.title.equalTo("t".repeat(128)))), is(true));
    }

    @Test
    void launchingAGameCountsAPlayOfItsSimMods() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        setUpTwoPlayerGame(hostSessionId);
        send(gpg("GameMods", "uids", TEST_MOD_UID), hostSessionId, HOST_ID);

        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);

        nextLobbyMessage("game.launch.success", forGame(gameId));
        eventually().until(() -> testDatabase.exists(ModStatsEntity.class, Restrict.all(
                _ModStatsEntity.modId.equalTo(TEST_MOD_ID),
                _ModStatsEntity.timesPlayed.equalTo(1))));
    }

    private int playCoopGame(boolean primary, boolean secondary) throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID, "coop");
        long joinerSessionId = connect(JOINER_ID);
        join(joinerSessionId, JOINER_ID, gameId);
        setUpCoopGame(hostSessionId);
        send(gpg("GameState", "Launching"), hostSessionId, HOST_ID);
        nextLobbyMessage("game.launch.success", forGame(gameId));

        // The game sends OperationComplete a few seconds after GameEnded
        send(gpg("GameEnded"), hostSessionId, HOST_ID);
        send(gpg("GameEnded"), joinerSessionId, JOINER_ID);
        send(gpg("OperationComplete", primary ? 1 : 0, secondary ? 1 : 0, "00:42:17"), hostSessionId, HOST_ID);
        // Coop games aren't rated, so no results are announced; the end time is saved together with the leaderboard
        eventually().until(() -> testDatabase.exists(GameEntity.class, Restrict.all(
                _GameEntity.id.equalTo(gameId),
                _GameEntity.endDateTime.notNull())));
        return gameId;
    }

    @Test
    void completedCoopOperationIsRecordedOnTheCoopLeaderboard() throws InterruptedException {
        int gameId = playCoopGame(true, true);

        assertThat(testDatabase.exists(GameEntity.class, Restrict.all(
                _GameEntity.id.equalTo(gameId),
                _GameEntity.featuredModId.equalTo(COOP_FEATURED_MOD_ID),
                _GameEntity.validity.equalTo(GameValidity.COOP_NOT_RANKED),
                _GameEntity.endDateTime.notNull())), is(true));
        assertThat(testDatabase.exists(CoopLeaderboardEntity.class, Restrict.all(
                _CoopLeaderboardEntity.gameId.equalTo(gameId),
                _CoopLeaderboardEntity.coopMapId.equalTo(COOP_MISSION_ID),
                _CoopLeaderboardEntity.numPlayers.equalTo(2),
                _CoopLeaderboardEntity.secondary.equalTo(true),
                _CoopLeaderboardEntity.completionTime.equalTo(LocalTime.of(0, 42, 17)))), is(true));
    }

    /// Coop games aren't rated, so other services aren't asked to process their results.
    @Test
    void finishedCoopGameAnnouncesNoResults() throws InterruptedException {
        int gameId = playCoopGame(true, true);

        // The results would be sent right after the end time was saved, so a second is plenty
        rabbit.lobbyMessages().assertNoMessage(received -> received.routingKey().equals("success.gameResults.create")
                                                           && forGame(gameId).test(json(received)),
                                               Duration.ofSeconds(1));
    }

    @Test
    void failedCoopOperationIsNotRecordedOnTheCoopLeaderboard() throws InterruptedException {
        int gameId = playCoopGame(false, false);

        assertThat(testDatabase.exists(GameEntity.class, Restrict.all(
                _GameEntity.id.equalTo(gameId),
                _GameEntity.validity.equalTo(GameValidity.COOP_NOT_RANKED))), is(true));
        assertThat(testDatabase.exists(CoopLeaderboardEntity.class, _CoopLeaderboardEntity.gameId.equalTo(gameId)),
                   is(false));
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
