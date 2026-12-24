package com.faforever.server.message.service;

import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameType;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertThrows;

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class ServiceMessageSerializationTest {

    @Inject
    JsonMapper jsonMapper;

    // ---- PlayerLockRequest (inbound) ----

    @Test
    void deserializePlayerLockAcquireRequest() {
        PlayerLockRequest request = jsonMapper.readValue("""
                                                         {
                                                           "request_id": "abc",
                                                           "player_id": 42,
                                                           "game_type": "matchmaker",
                                                           "action": {"@type": "acquire", "seconds_to_expiry": 30}
                                                         }
                                                         """, PlayerLockRequest.class);

        assertThat(request, equalTo(new PlayerLockRequest("abc", 42, new GameType.ServiceControlled("matchmaker"),
                                                          new PlayerLockRequest.Action.Acquire(
                                                                  Duration.ofSeconds(30)))));
    }

    @Test
    void deserializePlayerLockReleaseRequest() {
        PlayerLockRequest request = jsonMapper.readValue("""
                                                         {
                                                           "request_id": "abc",
                                                           "player_id": 42,
                                                           "game_type": "matchmaker",
                                                           "action": {"@type": "release"}
                                                         }
                                                         """, PlayerLockRequest.class);

        assertThat(request, equalTo(new PlayerLockRequest("abc", 42, new GameType.ServiceControlled("matchmaker"),
                                                          new PlayerLockRequest.Action.Release())));
    }

    @Test
    void deserializePlayerLockRequestWithUnknownActionFails() {
        assertThrows(Exception.class, () -> jsonMapper.readValue("""
                                                                 {
                                                                   "request_id": "abc",
                                                                   "player_id": 42,
                                                                   "game_type": "matchmaker",
                                                                   "action": {"@type": "steal"}
                                                                 }
                                                                 """, PlayerLockRequest.class));
    }

    // ---- PlayerLockResponse (outbound) ----

    @Test
    void serializePlayerLockAcceptedResponse() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                new PlayerLockResponse("abc", new PlayerLockResponse.State.Accepted()));

        JSONAssert.assertEquals("""
                                {"request_id": "abc", "state": {"@type": "accepted"}}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializePlayerLockRejectedResponse() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                new PlayerLockResponse("abc", new PlayerLockResponse.State.Rejected()));

        JSONAssert.assertEquals("""
                                {"request_id": "abc", "state": {"@type": "rejected"}}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- ServiceGameRequest (inbound) ----

    @Test
    void deserializeServiceGameRequest() {
        ServiceGameRequest request = jsonMapper.readValue("""
                                                          {
                                                            "request_id": "abc",
                                                            "game_title": "Ladder Game",
                                                            "map_name": "scmp_007",
                                                            "game_type": "matchmaker",
                                                            "game_options": {"Share": "ShareUntilDeath"},
                                                            "leaderboard_id": 2,
                                                            "featured_mod_id": 6,
                                                            "host_id": 1,
                                                            "player_launch_parameters": [
                                                              {
                                                                "session_id": 100,
                                                                "player_id": 1,
                                                                "map_position": 1,
                                                                "team": 2,
                                                                "faction": "uef"
                                                              },
                                                              {
                                                                "session_id": 200,
                                                                "player_id": 2,
                                                                "map_position": 2,
                                                                "team": 3,
                                                                "faction": "cybran"
                                                              }
                                                            ]
                                                          }
                                                          """, ServiceGameRequest.class);

        assertThat(request, equalTo(new ServiceGameRequest(
                "abc", "Ladder Game", "scmp_007", new GameType.ServiceControlled("matchmaker"),
                Map.of("Share", "ShareUntilDeath"), 2, 6, 1,
                List.of(new ServiceGameRequest.LaunchParameters(100, 1, 1, 2, Faction.UEF),
                        new ServiceGameRequest.LaunchParameters(200, 2, 2, 3, Faction.CYBRAN)))));
    }

    // ---- ServiceGameResponse (outbound) ----

    @Test
    void serializeServiceGameAcceptedResponse() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                new ServiceGameResponse("abc", new ServiceGameResponse.State.Accepted(7)));

        JSONAssert.assertEquals("""
                                {"request_id": "abc", "state": {"@type": "accepted", "game_id": 7}}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeServiceGameRejectedResponse() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                new ServiceGameResponse("abc", new ServiceGameResponse.State.Rejected()));

        JSONAssert.assertEquals("""
                                {"request_id": "abc", "state": {"@type": "rejected"}}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- GameLaunchResult (outbound) ----

    @Test
    void serializeGameLaunchSuccess() throws JSONException {
        String json = jsonMapper.writeValueAsString(new GameLaunchResult.Success(7));

        JSONAssert.assertEquals("""
                                {"@type": "success", "game_id": 7}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeGameLaunchSuccessWithoutRequestId() throws JSONException {
        String json = jsonMapper.writeValueAsString(new GameLaunchResult.Success(7));

        JSONAssert.assertEquals("""
                                {"@type": "success", "game_id": 7}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeGameLaunchFailure() throws JSONException {
        String json = jsonMapper.writeValueAsString(new GameLaunchResult.Failure(7, Set.of(1, 2)));

        JSONAssert.assertEquals("""
                                {"@type": "failure", "game_id": 7, "failed_player_ids": [1, 2]}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeGameLaunchFailureWithoutFailedPlayers() throws JSONException {
        String json = jsonMapper.writeValueAsString(new GameLaunchResult.Failure(7, Set.of()));

        JSONAssert.assertEquals("""
                                {"@type": "failure", "game_id": 7, "failed_player_ids": []}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- GameResultsCreate (outbound) ----

    @Test
    void serializeGameResultsCreate() throws JSONException {
        String json = jsonMapper.writeValueAsString(new GameResultsCreate(7, "ladder_1v1"));

        JSONAssert.assertEquals("""
                                {"game_id": 7, "rating_type": "ladder_1v1"}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- AchievementUpdate and EventUpdate (outbound, read by the FAF API in camelCase) ----

    @Test
    void serializeAchievementIncrement() throws JSONException {
        String json = jsonMapper.writeValueAsString(new AchievementUpdate.Increment(42, Achievement.ADDICT, 3));

        JSONAssert.assertEquals("""
                                {"playerId": 42, "achievementId": "805f268c-88aa-4073-aa2b-ea30700f70d6", "operation": "INCREMENT", "steps": 3}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeAchievementSetStepsAtLeast() throws JSONException {
        String json = jsonMapper.writeValueAsString(new AchievementUpdate.SetStepsAtLeast(42, Achievement.ADDICT, 3));

        JSONAssert.assertEquals("""
                                {"playerId": 42, "achievementId": "805f268c-88aa-4073-aa2b-ea30700f70d6", "operation": "SET_STEPS_AT_LEAST",
                                 "steps": 3}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeAchievementUnlock() throws JSONException {
        String json = jsonMapper.writeValueAsString(new AchievementUpdate.Unlock(42, Achievement.ADDICT));

        JSONAssert.assertEquals("""
                                {"playerId": 42, "achievementId": "805f268c-88aa-4073-aa2b-ea30700f70d6", "operation": "UNLOCK"}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeAchievementReveal() throws JSONException {
        String json = jsonMapper.writeValueAsString(new AchievementUpdate.Reveal(42, Achievement.ADDICT));

        JSONAssert.assertEquals("""
                                {"playerId": 42, "achievementId": "805f268c-88aa-4073-aa2b-ea30700f70d6", "operation": "REVEAL"}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeEventUpdate() throws JSONException {
        String json = jsonMapper.writeValueAsString(new EventUpdate(42, "event-id", 5));

        JSONAssert.assertEquals("""
                                {"playerId": 42, "eventId": "event-id", "count": 5}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- RatingUpdate (inbound) ----

    @Test
    void deserializeRatingUpdateIgnoringUnmappedFields() {
        RatingUpdate update = jsonMapper.readValue("""
                                                   {
                                                     "game_id": 7,
                                                     "player_id": 42,
                                                     "rating_type": "ladder_1v1",
                                                     "new_rating_mean": 1600.5,
                                                     "new_rating_deviation": 90.25,
                                                     "old_rating_mean": 1500.0,
                                                     "old_rating_deviation": 100.0,
                                                     "outcome": "VICTORY"
                                                   }
                                                   """, RatingUpdate.class);

        assertThat(update, equalTo(new RatingUpdate(7, 42, "ladder_1v1", 1600.5, 90.25)));
    }

    // ---- PlayerSessionState (inbound) ----

    @Test
    void deserializeNewPlayerSessionState() {
        PlayerSessionState state = jsonMapper.readValue("""
                                                        {
                                                          "player_id": 42,
                                                          "session_id": 100,
                                                          "ip_address": "127.0.0.1",
                                                          "state": {"@type": "new", "seconds_to_expiry": 30}
                                                        }
                                                        """, PlayerSessionState.class);

        assertThat(state, equalTo(new PlayerSessionState(42, 100, "127.0.0.1",
                                                         new PlayerSessionState.State.New(Duration.ofSeconds(30)))));
    }

    @Test
    void deserializeExistingPlayerSessionState() {
        PlayerSessionState state = jsonMapper.readValue("""
                                                        {
                                                          "player_id": 42,
                                                          "session_id": 100,
                                                          "ip_address": "127.0.0.1",
                                                          "state": {"@type": "existing", "seconds_to_expiry": 30}
                                                        }
                                                        """, PlayerSessionState.class);

        assertThat(state, equalTo(new PlayerSessionState(42, 100, "127.0.0.1",
                                                         new PlayerSessionState.State.Existing(
                                                                 Duration.ofSeconds(30)))));
    }

    @Test
    void deserializeGonePlayerSessionState() {
        PlayerSessionState state = jsonMapper.readValue("""
                                                        {
                                                          "player_id": 42,
                                                          "session_id": 100,
                                                          "ip_address": "127.0.0.1",
                                                          "state": {"@type": "gone"}
                                                        }
                                                        """, PlayerSessionState.class);

        assertThat(state, equalTo(new PlayerSessionState(42, 100, "127.0.0.1", new PlayerSessionState.State.Gone())));
    }

    @Test
    void deserializePlayerSessionStateWithoutIpAddress() {
        PlayerSessionState state = jsonMapper.readValue("""
                                                        {
                                                          "player_id": 42,
                                                          "session_id": 100,
                                                          "ip_address": null,
                                                          "state": {"@type": "gone"}
                                                        }
                                                        """, PlayerSessionState.class);

        assertThat(state.ipAddress(), equalTo("unknown"));
    }

    // ---- InboundGameMessage (inbound) ----

    @Test
    void deserializeInboundGameMessage() {
        InboundGameMessage<GameMessage.Client> message = jsonMapper.readValue("""
                                                                              {
                                                                                "session_id": 100,
                                                                                "player_id": 42,
                                                                                "message": {
                                                                                  "command": "game_join",
                                                                                  "request_id": "abc",
                                                                                  "uid": 7,
                                                                                  "password": null
                                                                                }
                                                                              }
                                                                              """, new TypeReference<>() {});

        assertThat(message, equalTo(new InboundGameMessage<GameMessage.Client>(
                100, 42, new GameMessage.JoinGameRequest("abc", 7, null))));
    }

    // ---- InboundGPGMessage (inbound) ----

    @Test
    void deserializeInboundGPGMessage() {
        InboundGPGMessage<GPGMessage.Client> message = jsonMapper.readValue("""
                                                                            {
                                                                              "session_id": 100,
                                                                              "player_id": 42,
                                                                              "message": {
                                                                                "target": "game",
                                                                                "command": "Chat",
                                                                                "args": ["hello"]
                                                                              }
                                                                            }
                                                                            """, new TypeReference<>() {});

        assertThat(message, equalTo(new InboundGPGMessage<>(
                100, 42, new GPGMessage.Wrapped<GPGMessage.Client>(new GPGMessage.Chat("hello")))));
    }

    // ---- OutboundGameMessage (outbound) ----

    @Test
    void serializeOutboundGameMessageForSession() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                OutboundGameMessage.forSession(100, new GameMessage.GameJoinFailed("1234", "Game is full", 7)));

        JSONAssert.assertEquals("""
                                {
                                  "target": {"@type": "session", "session_id": 100},
                                  "message": {"command": "game_join_failed", "request_id": "1234", "reason": "Game is full", "uid": 7}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeOutboundGameMessageForPlayer() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                OutboundGameMessage.forPlayer(42, new GameMessage.GameJoinFailed("1234", "Game is full", 7)));

        JSONAssert.assertEquals("""
                                {
                                  "target": {"@type": "player", "player_id": 42},
                                  "message": {"command": "game_join_failed", "request_id": "1234", "reason": "Game is full", "uid": 7}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeOutboundGameMessageForAll() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                OutboundGameMessage.forAll(new GameMessage.GameJoinFailed("1234", "Game is full", 7)));

        JSONAssert.assertEquals("""
                                {
                                  "target": {"@type": "all"},
                                  "message": {"command": "game_join_failed", "request_id": "1234", "reason": "Game is full", "uid": 7}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- OutboundGPGMessage (outbound) ----

    @Test
    void serializeOutboundGPGMessageForSession() throws JSONException {
        String json = jsonMapper.writeValueAsString(
                OutboundGPGMessage.forSession(100, new GPGMessage.HostGame("scmp_007")));

        JSONAssert.assertEquals("""
                                {
                                  "target": {"@type": "session", "session_id": 100},
                                  "message": {"target": "game", "command": "HostGame", "args": ["scmp_007"]}
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- LobbySchemaDetails (outbound) ----

    @Test
    void serializeInboundLobbySchemaDetails() throws JSONException {
        ObjectNode schema = jsonMapper.createObjectNode().put("type", "object");

        String json = jsonMapper.writeValueAsString(
                new LobbySchemaDetails("game_join", LobbySchemaDetails.Direction.INBOUND, schema, "game"));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_join",
                                  "direction": "inbound",
                                  "schema": {"type": "object"},
                                  "route": "game"
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeOutboundLobbySchemaDetails() throws JSONException {
        ObjectNode schema = jsonMapper.createObjectNode().put("type", "object");

        String json = jsonMapper.writeValueAsString(
                new LobbySchemaDetails("game_launch", LobbySchemaDetails.Direction.OUTBOUND, schema, "game"));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_launch",
                                  "direction": "outbound",
                                  "schema": {"type": "object"},
                                  "route": "game"
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }
}
