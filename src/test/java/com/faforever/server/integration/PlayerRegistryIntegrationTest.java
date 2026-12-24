package com.faforever.server.integration;

import com.faforever.server.player.dto.LeaderboardRating;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

@QuarkusTest
@WithTestResource(FafDbMigrationResource.class)
class PlayerRegistryIntegrationTest extends IntegrationTestBase {

    // Inserted by the faf-db migrations
    private static final int GLOBAL_LEADERBOARD_ID = 1;

    @Test
    void newSessionIsSentTheGamesItCanSee() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);

        long joinerSessionId = connect(JOINER_ID);

        JsonNode game = nextGameInfo(forSession(joinerSessionId), gameId);
        assertThat(game.path("title").asString(), is("Integration Game"));
        assertThat(game.path("host").asString(), is(HOST_NAME));
        assertThat(game.path("state").asString(), is("open"));
        assertThat(game.path("mapname").asString(), is(MAP));
        assertThat(game.path("featured_mod").asString(), is("faf"));
    }

    @Test
    void newSessionIsNotSentTheGamesHiddenFromIt() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);

        long foeSessionId = connect(FOE_ID);

        JsonNode listing = nextOutbound(forSession(foeSessionId), "game_info");
        assertThat(listsGame(listing, gameId), is(false));
    }

    @Test
    void changedGamesAreSentToThePlayersThatCanSeeThem() throws InterruptedException {
        long hostSessionId = connect(HOST_ID);
        int gameId = hostLobby(hostSessionId, HOST_ID);
        long joinerSessionId = connect(JOINER_ID);
        nextGameInfo(forSession(joinerSessionId), gameId);
        long foeSessionId = connect(FOE_ID);
        assertThat(listsGame(nextOutbound(forSession(foeSessionId), "game_info"), gameId), is(false));

        playerRegistry.sendDirtyGames();

        // The host has a foe, so the game is listed to each player that may see it rather than to all. The players are
        // sent their listings in no particular order.
        Set<JsonNode> targets = new HashSet<>();
        for (int i = 0; i < 2; i++) {
            targets.add(json(nextOutboundMessage(_ -> true, "game_info", message -> listsGame(message, gameId)))
                                .path("target"));
        }
        assertThat(targets, is(Set.of(playerTarget(HOST_ID), playerTarget(JOINER_ID))));
        rabbit.clientMessages().assertNoMessage(received -> listsGame(json(received).path("message"), gameId),
                                                Duration.ofSeconds(1));
    }

    @Test
    void ratingUpdateChangesThePlayersRating() {
        connect(HOST_ID);

        rabbit.publishToLobby("success.rating.update", """
                                                       {"game_id": 1, "player_id": %d, "rating_type": "global",
                                                        "new_rating_mean": 1600.0, "new_rating_deviation": 90.0}
                                                       """.formatted(HOST_ID));

        eventually().until(() -> new LeaderboardRating(GLOBAL_LEADERBOARD_ID, 1600, 90).equals(
                playerRegistry.rating(HOST_ID, GLOBAL_LEADERBOARD_ID)));
    }

    private JsonNode playerTarget(int playerId) {
        return jsonMapper.readTree("""
                                   {"@type": "player", "player_id": %d}
                                   """.formatted(playerId));
    }

    private static boolean listsGame(JsonNode gameInfoList, int gameId) {
        return gameInfoList.path("games").valueStream()
                           .anyMatch(game -> game.path("uid").asInt() == gameId);
    }
}
