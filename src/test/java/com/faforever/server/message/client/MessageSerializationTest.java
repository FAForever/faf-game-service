package com.faforever.server.message.client;

import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameAccess;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.LobbyMode;
import com.faforever.server.message.client.dto.OptionValue;
import com.faforever.server.message.client.dto.ResultDetails;
import com.faforever.server.message.client.dto.SlotOption;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import jakarta.inject.Inject;
import org.json.JSONException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

@NullMarked
@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class MessageSerializationTest {

    @Inject
    JsonMapper jsonMapper;

    private String serializeGameServer(GameMessage.Server message) {
        return jsonMapper.writeValueAsString(message);
    }

    private GameMessage.Client deserializeGameClient(String json) {
        return jsonMapper.readValue(json, GameMessage.Client.class);
    }

    private String serializeGPGServer(GPGMessage.Server message) {
        return jsonMapper.writeValueAsString(new GPGMessage.Wrapped<>(message));
    }

    private GPGMessage.Client deserializeGPGClient(String json) {
        return jsonMapper.<GPGMessage.Wrapped<GPGMessage.Client>>readValue(json, new TypeReference<>() {}).content();
    }

    // ---- Server messages ----

    @Test
    void serializeGameJoinFailed() throws JSONException {
        String json = serializeGameServer(new GameMessage.GameJoinFailed("1234", "Game is full", 42));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_join_failed",
                                  "request_id": "1234",
                                  "reason": "Game is full",
                                  "uid": 42
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeGameRestoreFailed() throws JSONException {
        String json = serializeGameServer(new GameMessage.GameRestoreFailed("1234", "game_not_found", 42));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_restore_failed",
                                  "request_id": "1234",
                                  "reason": "game_not_found",
                                  "uid": 42
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeGameHostFailed() throws JSONException {
        String json = serializeGameServer(new GameMessage.GameHostFailed("1234", "title_empty"));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_host_failed",
                                  "request_id": "1234",
                                  "reason": "title_empty"
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeGameLaunchResponse() throws JSONException {
        String json = serializeGameServer(
                new GameMessage.GameLaunchResponse(7, "Test Game", "faf", LobbyMode.AUTO_LOBBY,
                                                   new GameType.ServiceControlled("matchmaker"),
                                                   "ladder_1v1", "scmp_007", 2, 2, Map.of("Share", "ShareUntilDeath"),
                                                   1, Faction.CYBRAN));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_launch",
                                  "uid": 7,
                                  "name": "Test Game",
                                  "mod": "faf",
                                  "init_mode": 1,
                                  "game_type": "matchmaker",
                                  "rating_type": "ladder_1v1",
                                  "mapname": "scmp_007",
                                  "map_position": 2,
                                  "expected_players": 2,
                                  "game_options": {"Share": "ShareUntilDeath"},
                                  "team": 1,
                                  "faction": "cybran",
                                  "args": []
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeGameLaunchResponseWithNulls() throws JSONException {
        String json = serializeGameServer(
                new GameMessage.GameLaunchResponse(7, "Test Game", "faf", LobbyMode.DEFAULT_LOBBY,
                                                   GameType.PlayerControlled.CUSTOM,
                                                   "global", "scmp_007", null, null, Map.of(), null, null));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_launch",
                                  "uid": 7,
                                  "name": "Test Game",
                                  "mod": "faf",
                                  "init_mode": 0,
                                  "game_type": "custom",
                                  "rating_type": "global",
                                  "mapname": "scmp_007",
                                  "map_position": null,
                                  "expected_players": null,
                                  "game_options": {},
                                  "team": null,
                                  "faction": null,
                                  "args": []
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeGameInfoList() throws JSONException {
        GameInfo gameInfo = new GameInfo(5, "Test Game", "host", GameType.PlayerControlled.CUSTOM, 8, 3,
                                         GameVisibility.PRIVATE, true,
                                         GameStatus.OPEN, "faf", "global", Map.of("uid-1", "Some Mod"), "scmp_007",
                                         OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC).toInstant(),
                                         1767323045L, 800, 1200, true, Map.of(1, Set.of("test")),
                                         Set.of(new GameInfo.Team(1, Set.of(2))));

        String json = serializeGameServer(new GameMessage.GameInfoList(List.of(gameInfo)));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_info",
                                  "games": [
                                    {
                                      "command": "game_info",
                                      "uid": 5,
                                      "title": "Test Game",
                                      "host": "host",
                                      "game_type": "custom",
                                      "max_players": 8,
                                      "num_players": 3,
                                      "visibility": "friends",
                                      "password_protected": true,
                                      "state": "open",
                                      "featured_mod": "faf",
                                      "rating_type": "global",
                                      "sim_mods": {"uid-1": "Some Mod"},
                                      "mapname": "scmp_007",
                                      "map_file_path": "maps/scmp_007.zip",
                                      "hosted_at": "2026-01-02T03:04:05Z",
                                      "launched_at": 1767323045,
                                      "rating_min": 800,
                                      "rating_max": 1200,
                                      "teams_ids": [{"team_id": 1, "player_ids": [2]}],
                                      "teams": {
                                          "1": ["test"]
                                      },
                                      "enforce_rating_range": true
                                    }
                                  ]
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    @Test
    void serializeEmptyGameInfoList() throws JSONException {
        String json = serializeGameServer(new GameMessage.GameInfoList(List.of()));

        JSONAssert.assertEquals("""
                                {"command": "game_info", "games": []}
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- Client messages ----

    @Test
    void deserializeHostGameRequest() {
        GameMessage.Client message = deserializeGameClient("""
                                                           {
                                                             "command": "game_host",
                                                             "request_id": "req-1",
                                                             "mapname": "scmp_007",
                                                             "title": "Test Game",
                                                             "mod": "faf",
                                                             "options": [true, false],
                                                             "version": 3,
                                                             "access": "password",
                                                             "password": "secret",
                                                             "visibility": "friends",
                                                             "rating_min": 800,
                                                             "rating_max": 1200,
                                                             "enforce_rating_range": true
                                                           }
                                                           """);

        assertThat(message, instanceOf(GameMessage.HostGameRequest.class));
        GameMessage.HostGameRequest request = (GameMessage.HostGameRequest) message;
        assertThat(request.requestId(), is("req-1"));
        assertThat(request.command(), is(GameMessage.HostGameRequest.COMMAND));
        assertThat(request.mapName(), is("scmp_007"));
        assertThat(request.title(), is("Test Game"));
        assertThat(request.featuredMod(), is("faf"));
        //noinspection deprecation
        assertThat(request.options(), equalTo(new boolean[]{true, false}));
        //noinspection deprecation
        assertThat(request.version(), is(3));
        assertThat(request.access(), is(GameAccess.PASSWORD));
        assertThat(request.password(), is("secret"));
        assertThat(request.visibility(), is(GameVisibility.PRIVATE));
        assertThat(request.ratingMin(), is(800));
        assertThat(request.ratingMax(), is(1200));
        assertThat(request.enforceRatingRange(), is(true));
    }

    @Test
    void deserializeHostGameRequestWithOptionalFieldsAbsent() {
        GameMessage.Client message = deserializeGameClient("""
                                                           {
                                                             "command": "game_host",
                                                             "request_id": "req-2",
                                                             "title": "Test Game",
                                                             "access": "public",
                                                             "visibility": "public",
                                                             "enforce_rating_range": false
                                                           }
                                                           """);

        GameMessage.HostGameRequest request = (GameMessage.HostGameRequest) message;
        assertThat(request.mapName(), nullValue());
        assertThat(request.featuredMod(), nullValue());
        assertThat(request.password(), nullValue());
        assertThat(request.ratingMin(), nullValue());
        assertThat(request.ratingMax(), nullValue());
        assertThat(request.access(), is(GameAccess.PUBLIC));
        assertThat(request.visibility(), is(GameVisibility.PUBLIC));
        //noinspection deprecation
        assertThat(request.options(), nullValue());
        //noinspection deprecation
        assertThat(request.version(), nullValue());
    }

    @Test
    void deserializeJoinGameRequest() {
        GameMessage.Client message = deserializeGameClient("""
                                                           {"command": "game_join", "request_id": "req-3", "uid": 42, "password": "secret"}
                                                           """);

        assertThat(message, is(new GameMessage.JoinGameRequest("req-3", 42, "secret")));
        assertThat(message.command(), is(GameMessage.JoinGameRequest.COMMAND));
    }

    @Test
    void deserializeJoinGameRequestWithoutPassword() {
        GameMessage.Client message = deserializeGameClient("""
                                                           {"command": "game_join", "request_id": "req-4", "uid": 42}
                                                           """);

        assertThat(message, is(new GameMessage.JoinGameRequest("req-4", 42, null)));
    }

    @Test
    void deserializeRestoreGameSessionRequest() {
        GameMessage.Client message = deserializeGameClient("""
                                                           {"command": "restore_game_session", "request_id": "req-5", "game_id": 42}
                                                           """);

        assertThat(message, is(new GameMessage.RestoreGameSessionRequest("req-5", 42)));
        assertThat(message.command(), is(GameMessage.RestoreGameSessionRequest.COMMAND));
    }

    // ---- GPG client messages, per faf-re docs/GPGNET_MESSAGES.md section 3 ----

    /// The doc's example signaling message: the JSON text of the adapter's CandidatesMessage.
    private static final String CANDIDATES_MESSAGE = """
                                                     {
                                                     	"srcId": 101,
                                                     	"destId": 102,
                                                     	"password": "6cmvb8d7e03sma550p6dtta5vn",
                                                     	"ufrag": "eb31i1k68fj1m5",
                                                     	"candidates": [
                                                     		{
                                                     			"foundation": "1",
                                                     			"protocol": "udp",
                                                     			"priority": 2130706431,
                                                     			"ip": "192.0.2.77",
                                                     			"port": 6112,
                                                     			"type": "HOST_CANDIDATE",
                                                     			"generation": 0,
                                                     			"id": "abc",
                                                     			"relAddr": null,
                                                     			"relPort": 0
                                                     		}
                                                     	]
                                                     }""";

    private static Object lowerCase(Object arg) {
        return arg instanceof String text ? text.toLowerCase(Locale.ROOT) : arg;
    }

    private static Object upperCase(Object arg) {
        return arg instanceof String text ? text.toUpperCase(Locale.ROOT) : arg;
    }

    /// Wraps a command and its args in the GPG envelope.
    private GPGMessage.Client deserializeGPGCommand(String command, List<Object> args) {
        return deserializeGPGClient(
                jsonMapper.writeValueAsString(Map.of("command", command, "target", "game", "args", args)));
    }

    /// A GPG command with its invalid args as the client sends them.
    private record GPGInvalidCase(
            String command,
            List<Object> args
    ) {}

    /// A GPG command with its args as the client sends them, and the message it should map to.
    private record GPGClientCase(
            String command,
            List<Object> args,
            GPGMessage.Client expected
    ) {}

    /// Valid messages whose command and args are matched case-insensitively.
    static List<GPGClientCase> gpgClientMessages() {
        List<GPGClientCase> cases = new ArrayList<>();
        // each Known value as the client sends it; the switches have no default, so adding a Known constant
        // does not compile until it has a case here
        for (GPGMessage.GameState.Value.Known known : GPGMessage.GameState.Value.Known.values()) {
            String value = switch (known) {
                case IDLE -> "Idle";
                case LOBBY -> "Lobby";
                case LAUNCHING -> "Launching";
                case ENDED -> "Ended";
            };
            cases.add(new GPGClientCase("GameState", List.of(value), new GPGMessage.GameState(known)));
        }
        for (GPGMessage.LaunchStatus.Status.Known known : GPGMessage.LaunchStatus.Status.Known.values()) {
            String value = switch (known) {
                case CONNECTING -> "Connecting";
                case MISSING_LOCAL_PEERS -> "Missing local peers";
                case REJOINING -> "Rejoining";
                case READY -> "Ready";
                case EJECTED -> "Ejected";
                case REJECTED -> "Rejected";
                case FAILED -> "Failed";
                case HOSTING -> "Hosting";
            };
            cases.add(new GPGClientCase("LaunchStatus", List.of(value), new GPGMessage.LaunchStatus(known)));
        }
        for (ResultDetails.Outcome.Known known : ResultDetails.Outcome.Known.values()) {
            String value = switch (known) {
                case VICTORY -> "victory";
                case DEFEAT -> "defeat";
                case DRAW -> "draw";
                case MUTUAL_DRAW -> "mutual_draw";
            };
            int score = switch (known) {
                case VICTORY -> 10;
                case DEFEAT -> -10;
                case DRAW, MUTUAL_DRAW -> 0;
            };
            cases.add(new GPGClientCase("GameResult", List.of(1, value + " " + score),
                                        new GPGMessage.GameResult(1, new ResultDetails(known, score, List.of()))));
        }
        for (GPGMessage.Bottleneck.Kind.Known known : GPGMessage.Bottleneck.Kind.Known.values()) {
            String value = switch (known) {
                case NOTHING -> "nothing";
                case READINESS -> "readiness";
                case DATA -> "data";
                case ACK -> "ack";
            };
            cases.add(new GPGClientCase("Bottleneck", List.of(value, "1", "2", "3.0"),
                                        new GPGMessage.Bottleneck(known, 1, List.of(2), 3.0)));
        }
        // the doc's Bottleneck example
        cases.add(new GPGClientCase("Bottleneck", List.of("data", "19508", "517268,516974,344419", "5980.1"),
                                    new GPGMessage.Bottleneck(GPGMessage.Bottleneck.Kind.Known.DATA, 19508,
                                                              List.of(517268, 516974, 344419), 5980.1)));
        // GameOption
        cases.add(new GPGClientCase("GameOption", List.of("Victory", "demoralization"),
                                    new GameOption.Victory(GameOption.Victory.Known.DEMORALIZATION)));
        // PlayerOption
        cases.add(new GPGClientCase("PlayerOption", List.of("123456", "Faction", 2),
                                    new GPGMessage.PlayerOption(123456, new SlotOption.Faction(2))));
        // ClearSlot, GameMods
        cases.add(new GPGClientCase("ClearSlot", List.of(3), new GPGMessage.ClearSlot(3)));
        cases.add(new GPGClientCase("GameMods", List.of("activated", 1), new GPGMessage.GameMods.Activated(1)));
        cases.add(new GPGClientCase("GameMods", List.of("activated", 0), new GPGMessage.GameMods.Activated(0)));
        // peers
        cases.add(new GPGClientCase("Disconnected", List.of("123456"), new GPGMessage.Disconnected("123456")));
        cases.add(new GPGClientCase("EstablishedPeer", List.of("123456"), new GPGMessage.EstablishedPeer("123456")));
        cases.add(new GPGClientCase("DisconnectedPeer", List.of("123456"),
                                    new GPGMessage.DisconnectedPeer("123456")));
        // OperationComplete, BEAT
        cases.add(new GPGClientCase("OperationComplete", List.of(1, 0, "00:42:17"),
                                    new GPGMessage.OperationComplete(true, false, LocalTime.of(0, 42, 17))));
        cases.add(new GPGClientCase("OperationComplete", List.of(0, 1, "01:05:00"),
                                    new GPGMessage.OperationComplete(false, true, LocalTime.of(1, 5))));
        cases.add(new GPGClientCase("BEAT", List.of(6000, 0), new GPGMessage.Beat(6000, 0)));
        // commands without args
        cases.add(new GPGClientCase("GameFull", List.of(), new GPGMessage.GameFull()));
        cases.add(new GPGClientCase("EnforceRating", List.of(), new GPGMessage.EnforceRating()));
        cases.add(new GPGClientCase("GameEnded", List.of(), new GPGMessage.GameEnded()));
        cases.add(new GPGClientCase("Rehost", List.of(), new GPGMessage.Rehost()));
        cases.add(new GPGClientCase("BottleneckCleared", List.of(), new GPGMessage.BottleneckCleared()));
        return cases;
    }

    @ParameterizedTest
    @MethodSource("gpgClientMessages")
    void deserializeGPGClientMessage(@SkipInject GPGClientCase message) {
        String command = message.command();
        List<Object> args = message.args();
        assertThat(deserializeGPGCommand(command, args), is(message.expected()));
        assertThat(deserializeGPGCommand(command.toLowerCase(Locale.ROOT),
                                         args.stream().map(MessageSerializationTest::lowerCase).toList()),
                   is(message.expected()));
        assertThat(deserializeGPGCommand(command.toUpperCase(Locale.ROOT),
                                         args.stream().map(MessageSerializationTest::upperCase).toList()),
                   is(message.expected()));
    }

    /// Valid messages whose args carry text the server keeps verbatim; only their command is matched
    /// case-insensitively.
    private static final List<GPGClientCase> GPG_TEXT_MESSAGES = List.of(
            // a map path
            new GPGClientCase("GameOption", List.of("ScenarioFile", "/maps/scmp_009/scmp_009_scenario.lua"),
                              new GameOption.ScenarioFile("/maps/scmp_009/scmp_009_scenario.lua")),
            // an AI name
            new GPGClientCase("AIOption", List.of("AI: Adaptive", "Team", 3),
                              new GPGMessage.AIOption("AI: Adaptive", new SlotOption.Team(3))),
            // mod uids; multiple uids are space separated
            new GPGClientCase("GameMods", List.of("uids", "e7846e9b-23a4-4b95-ae3a-fb69b289a585"),
                              new GPGMessage.GameMods.Uids(Set.of("e7846e9b-23a4-4b95-ae3a-fb69b289a585"))),
            new GPGClientCase("GameMods", List.of("uids", "uid-a uid-b uid-c"),
                              new GPGMessage.GameMods.Uids(Set.of("uid-a", "uid-b", "uid-c"))),
            // a chat message
            new GPGClientCase("Chat", List.of("gl hf"), new GPGMessage.Chat("gl hf")),
            // IceMsg: the client forwards the adapter's onIceMsg as IceMsg [receiver id, msg text]
            new GPGClientCase("IceMsg", List.of(102, CANDIDATES_MESSAGE),
                              new GPGMessage.IceMsg(102, CANDIDATES_MESSAGE)),
            // the server only relays msg to the receiver, so it must not be reformatted; it is opaque even if not JSON
            new GPGClientCase("IceMsg", List.of(102, "{ \"srcId\" : 101 ,\n \"candidates\" : [ ] }"),
                              new GPGMessage.IceMsg(102, "{ \"srcId\" : 101 ,\n \"candidates\" : [ ] }")),
            new GPGClientCase("IceMsg", List.of(102, "not json"), new GPGMessage.IceMsg(102, "not json")),
            // TeamkillHappened / TeamkillReport player names; an id is the int 0 (not text) when the army has no client
            new GPGClientCase("TeamkillHappened", List.of(412, "123456", "Victim", "654321", "Killer"),
                              new GPGMessage.TeamkillHappened(412, 123456, "Victim", 654321, "Killer")),
            new GPGClientCase("TeamkillHappened", List.of(412, 0, "-", "654321", "Killer"),
                              new GPGMessage.TeamkillHappened(412, 0, "-", 654321, "Killer")),
            new GPGClientCase("TeamkillReport", List.of(412, "123456", "Victim", "654321", "Killer"),
                              new GPGMessage.TeamkillReport(412, "123456", "Victim", "654321", "Killer")),
            // Desync hashes
            new GPGClientCase("Desync",
                              List.of(1234, 1, "9e107d9d372bb6826bd81d3542a419d6", "e4d909c290d0fb1ca068ffaddf22cbd0"),
                              new GPGMessage.Desync(1234, 1, "9e107d9d372bb6826bd81d3542a419d6",
                                                    "e4d909c290d0fb1ca068ffaddf22cbd0")),
            // GameResult: words before the outcome are metadata, kept verbatim
            new GPGClientCase("GameResult", List.of(2, "Recall defeat -5"),
                              new GPGMessage.GameResult(2, new ResultDetails(ResultDetails.Outcome.Known.DEFEAT, -5,
                                                                             List.of("Recall")))),
            // Stats XML
            new GPGClientCase("Stats", List.of("<?xml version=\"1.0\"?><GameStats></GameStats>"),
                              new GPGMessage.XMLStats("<?xml version=\"1.0\"?><GameStats></GameStats>")),
            // Nat Packet
            new GPGClientCase("ProcessNatPacket", List.of("192.168.0.1:6112", "AQID"),
                              new GPGMessage.ProcessNatPacket("192.168.0.1:6112", "AQID"))
                                                                        );

    @ParameterizedTest
    @FieldSource("GPG_TEXT_MESSAGES")
    void deserializeGPGClientMessageWithText(@SkipInject GPGClientCase message) {
        String command = message.command();
        assertThat(deserializeGPGCommand(command, message.args()), is(message.expected()));
        assertThat(deserializeGPGCommand(command.toLowerCase(Locale.ROOT), message.args()), is(message.expected()));
        assertThat(deserializeGPGCommand(command.toUpperCase(Locale.ROOT), message.args()), is(message.expected()));
    }

    /// Known commands carrying values with no Known constant, which keep their raw text.
    private static final List<GPGClientCase> GPG_UNKNOWN_VALUES = List.of(
            new GPGClientCase("GameState", List.of("End"),
                              new GPGMessage.GameState(new GPGMessage.GameState.Value.Unknown("End"))),
            // "unknown" is a documented kind with no Known constant; the id list may be empty
            new GPGClientCase("Bottleneck", List.of("unknown", "19508", "", "0.0"),
                              new GPGMessage.Bottleneck(new GPGMessage.Bottleneck.Kind.Unknown("unknown"), 19508,
                                                        List.of(), 0.0)),
            new GPGClientCase("LaunchStatus", List.of("Hung"),
                              new GPGMessage.LaunchStatus(new GPGMessage.LaunchStatus.Status.Unknown("Hung"))),
            new GPGClientCase("GameResult", List.of(1, "surrender 0"),
                              new GPGMessage.GameResult(1, new ResultDetails(
                                      new ResultDetails.Outcome.Unknown("surrender"), 0, List.of()))));

    @ParameterizedTest
    @FieldSource("GPG_UNKNOWN_VALUES")
    void deserializeGPGClientMessageWithUnknownValue(@SkipInject GPGClientCase message) {
        assertThat(deserializeGPGCommand(message.command(), message.args()), is(message.expected()));
    }

    // ---- Game options, per faf-re docs/GPGNET_MESSAGES.md "GameOption" ----

    private GPGMessage.Client deserializeGameOption(String key, Object value) {
        return deserializeGPGClient(jsonMapper.writeValueAsString(
                Map.of("command", "GameOption", "target", "game", "args", List.of(key, value))));
    }

    private record GameOptionCase(
            String key,
            Object value,
            GPGMessage.Client expected
    ) {}

    /// The server treats false, "false", "off", "no" and 0 as disabled, case-insensitively; the matching enabled
    /// values are accepted as well. Values may arrive as strings or as ints (booleans are sent as 1/0).
    private record ToggleCase(
            Object value,
            GameOption.TrueFalse expected
    ) {}

    private static final List<ToggleCase> TOGGLE_VALUES = List.of(
            new ToggleCase("True", GameOption.TrueFalse.TRUE),
            new ToggleCase("On", GameOption.TrueFalse.TRUE),
            new ToggleCase("Yes", GameOption.TrueFalse.TRUE),
            new ToggleCase("1", GameOption.TrueFalse.TRUE),
            new ToggleCase(1, GameOption.TrueFalse.TRUE),
            new ToggleCase("False", GameOption.TrueFalse.FALSE),
            new ToggleCase("Off", GameOption.TrueFalse.FALSE),
            new ToggleCase("No", GameOption.TrueFalse.FALSE),
            new ToggleCase("0", GameOption.TrueFalse.FALSE),
            new ToggleCase(0, GameOption.TrueFalse.FALSE));

    /// Valid options; their keys and values are matched case-insensitively.
    static List<GameOptionCase> gameOptions() {
        List<GameOptionCase> cases = new ArrayList<>();
        // each Known value as the lobby sends it; the switches have no default, so adding a Known constant
        // does not compile until it has a case here
        for (GameOption.Victory.Known known : GameOption.Victory.Known.values()) {
            String value = switch (known) {
                case DEMORALIZATION -> "demoralization";
                case DOMINATION -> "domination";
                case ERADICATION -> "eradication";
                case SANDBOX -> "sandbox";
                case DECAPITATION -> "decapitation";
            };
            cases.add(new GameOptionCase("Victory", value, new GameOption.Victory(known)));
        }
        for (GameOption.FogOfWar.Known known : GameOption.FogOfWar.Known.values()) {
            String value = switch (known) {
                case NONE -> "none";
                case EXPLORED -> "explored";
            };
            cases.add(new GameOptionCase("FogOfWar", value, new GameOption.FogOfWar(known)));
        }
        for (GameOption.TeamLock.Known known : GameOption.TeamLock.Known.values()) {
            String value = switch (known) {
                case LOCKED -> "locked";
                case UNLOCKED -> "unlocked";
            };
            cases.add(new GameOptionCase("TeamLock", value, new GameOption.TeamLock(known)));
        }
        for (GameOption.GameSpeed.Known known : GameOption.GameSpeed.Known.values()) {
            String value = switch (known) {
                case NORMAL -> "normal";
                case FAST -> "fast";
                case ADJUSTABLE -> "adjustable";
            };
            cases.add(new GameOptionCase("GameSpeed", value, new GameOption.GameSpeed(known)));
        }
        for (GameOption.Share.Known known : GameOption.Share.Known.values()) {
            String value = switch (known) {
                case FULL_SHARE -> "FullShare";
                case SHARE_UNTIL_DEATH -> "ShareUntilDeath";
                case PARTIAL_SHARE -> "PartialShare";
                case TRANSFER_TO_KILLER -> "TransferToKiller";
                case DEFECTORS -> "Defectors";
                case CIVILIAN_DESERT -> "CivilianDesert";
            };
            cases.add(new GameOptionCase("Share", value, new GameOption.Share(known)));
        }
        for (GameOption.TeamSpawn.Known known : GameOption.TeamSpawn.Known.values()) {
            String value = switch (known) {
                case FIXED -> "fixed";
                case RANDOM -> "random";
                case BALANCED -> "balanced";
                case BALANCED_FLEX -> "balanced_flex";
                case RANDOM_REVEAL -> "random_reveal";
                case BALANCED_REVEAL -> "balanced_reveal";
                case BALANCED_REVEAL_MIRRORED -> "balanced_reveal_mirrored";
                case BALANCED_FLEX_REVEAL -> "balanced_flex_reveal";
            };
            cases.add(new GameOptionCase("TeamSpawn", value, new GameOption.TeamSpawn(known)));
        }
        for (GameOption.Difficulty.Known known : GameOption.Difficulty.Known.values()) {
            int intValue = switch (known) {
                case EASY -> 1;
                case NORMAL -> 2;
                case HARD -> 3;
            };
            String strValueInt = String.valueOf(intValue);
            String strValueWord = switch (known) {
                case EASY -> "easy";
                case NORMAL -> "normal";
                case HARD -> "hard";
            };
            cases.add(new GameOptionCase("Difficulty", intValue, new GameOption.Difficulty(known)));
            cases.add(new GameOptionCase("Difficulty", strValueInt, new GameOption.Difficulty(known)));
            cases.add(new GameOptionCase("Difficulty", strValueWord, new GameOption.Difficulty(known)));
        }
        // on/off options accept every toggle value
        for (ToggleCase toggle : TOGGLE_VALUES) {
            cases.add(new GameOptionCase("Unranked", toggle.value(), new GameOption.Unranked(toggle.expected())));
            cases.add(new GameOptionCase("CheatsEnabled", toggle.value(),
                                         new GameOption.CheatsEnabled(toggle.expected())));
            cases.add(new GameOptionCase("PrebuiltUnits", toggle.value(),
                                         new GameOption.PrebuiltUnits(toggle.expected())));
            cases.add(new GameOptionCase("AIReplacement", toggle.value(),
                                         new GameOption.AIReplacement(toggle.expected())));
            cases.add(new GameOptionCase("RestrictedCategories", toggle.value(),
                                         new GameOption.RestrictedCategories(toggle.expected())));
            cases.add(new GameOptionCase("RevealCivilians", toggle.value(),
                                         new GameOption.RevealCivilians(toggle.expected())));
            cases.add(new GameOptionCase("Expansion", toggle.value(), new GameOption.Expansion(toggle.expected())));
        }
        // NoRushOption; "Off" means disabled, which the server treats the same as 0
        cases.add(new GameOptionCase("NoRushOption", 0,
                                     new GameOption.NoRushOption(GameOption.NoRushOption.Off.INSTANCE)));
        cases.add(new GameOptionCase("NoRushOption", "Off",
                                     new GameOption.NoRushOption(GameOption.NoRushOption.Off.INSTANCE)));
        cases.add(new GameOptionCase("NoRushOption", "10",
                                     new GameOption.NoRushOption(new GameOption.NoRushOption.On(10))));
        cases.add(new GameOptionCase("NoRushOption", 10,
                                     new GameOption.NoRushOption(new GameOption.NoRushOption.On(10))));
        return cases;
    }

    @ParameterizedTest
    @MethodSource("gameOptions")
    void deserializeGameOption(@SkipInject GameOptionCase gameOption) {
        String key = gameOption.key();
        Object value = gameOption.value();
        assertThat(deserializeGameOption(key, value), is(gameOption.expected()));
        assertThat(deserializeGameOption(key.toLowerCase(Locale.ROOT), lowerCase(value)), is(gameOption.expected()));
        assertThat(deserializeGameOption(key.toUpperCase(Locale.ROOT), upperCase(value)), is(gameOption.expected()));
    }

    /// Unknown values and keys, which keep their raw text.
    private static final List<GameOptionCase> UNKNOWN_GAME_OPTIONS = List.of(
            // unknown values of known keys
            new GameOptionCase("Victory", "kingofthehill",
                               new GameOption.Victory(new GameOption.Unknown("kingofthehill"))),
            new GameOptionCase("Unranked", "maybe", new GameOption.Unranked(new GameOption.Unknown("maybe"))),
            new GameOptionCase("Unranked", 2, new GameOption.Unranked(new GameOption.Unknown("2"))),
            new GameOptionCase("CheatsEnabled", "sometimes",
                               new GameOption.CheatsEnabled(new GameOption.Unknown("sometimes"))),
            new GameOptionCase("CheatsEnabled", 2, new GameOption.CheatsEnabled(new GameOption.Unknown("2"))),
            new GameOptionCase("FogOfWar", "partial", new GameOption.FogOfWar(new GameOption.Unknown("partial"))),
            new GameOptionCase("TeamLock", "half", new GameOption.TeamLock(new GameOption.Unknown("half"))),
            new GameOptionCase("GameSpeed", "ludicrous",
                               new GameOption.GameSpeed(new GameOption.Unknown("ludicrous"))),
            new GameOptionCase("PrebuiltUnits", "Some", new GameOption.PrebuiltUnits(new GameOption.Unknown("Some"))),
            new GameOptionCase("NoRushOption", "soon",
                               new GameOption.NoRushOption(new GameOption.Unknown("soon"))),
            new GameOptionCase("Share", "NoShare", new GameOption.Share(new GameOption.Unknown("NoShare"))),
            new GameOptionCase("TeamSpawn", "Equal", new GameOption.TeamSpawn(new GameOption.Unknown("Equal"))),
            new GameOptionCase("Difficulty", "Medium", new GameOption.Difficulty(new GameOption.Unknown("Medium"))),
            new GameOptionCase("Difficulty", 4, new GameOption.Difficulty(new GameOption.Unknown("4"))),
            new GameOptionCase("Difficulty", 0, new GameOption.Difficulty(new GameOption.Unknown("0"))),
            new GameOptionCase("Expansion", "Late", new GameOption.Expansion(new GameOption.Unknown("Late"))),
            new GameOptionCase("Expansion", 2, new GameOption.Expansion(new GameOption.Unknown("2"))),
            new GameOptionCase("RevealCivilians", "Late",
                               new GameOption.RevealCivilians(new GameOption.Unknown("Late"))),
            new GameOptionCase("RevealCivilians", 2, new GameOption.RevealCivilians(new GameOption.Unknown("2"))),
            // documented keys the service has no dedicated type for keep their raw key and value
            new GameOptionCase("UnitCap", "1000", new GameOption.Other("UnitCap", new OptionValue.Str("1000"))),
            new GameOptionCase("Score", "no", new GameOption.Other("Score", new OptionValue.Str("no"))),
            // unknown keys
            new GameOptionCase("Sots", 8, new GameOption.Other("Sots", new OptionValue.Int(8))),
            new GameOptionCase("Categories", 0, new GameOption.Other("Categories", new OptionValue.Int(0))),
            new GameOptionCase("SomeModOption", "enabled",
                               new GameOption.Other("SomeModOption", new OptionValue.Str("enabled"))),
            new GameOptionCase("SomeModOption", 3, new GameOption.Other("SomeModOption", new OptionValue.Int(3))));

    @ParameterizedTest
    @FieldSource("UNKNOWN_GAME_OPTIONS")
    void deserializeUnknownGameOption(@SkipInject GameOptionCase gameOption) {
        assertThat(deserializeGameOption(gameOption.key(), gameOption.value()), is(gameOption.expected()));
    }

    /// Options are written as the `[key, value]` they are read from, which is how the game snapshots store them.
    @ParameterizedTest
    @MethodSource("gameOptions")
    void serializedGameOptionIsReadBack(@SkipInject GameOptionCase gameOption) {
        GPGMessage.Client option = gameOption.expected();
        assertThat(jsonMapper.readValue(jsonMapper.writeValueAsString(option), GameOption.class), is(option));
    }

    @ParameterizedTest
    @FieldSource("UNKNOWN_GAME_OPTIONS")
    void serializedUnknownGameOptionIsReadBack(@SkipInject GameOptionCase gameOption) {
        GPGMessage.Client option = gameOption.expected();
        assertThat(jsonMapper.readValue(jsonMapper.writeValueAsString(option), GameOption.class), is(option));
    }

    @Test
    void serializeGameOption() throws JSONException {
        JSONAssert.assertEquals("""
                                [["Share", "ShareUntilDeath"], ["TeamSpawn", "BALANCED_REVEAL_MIRRORED"],
                                 ["NoRushOption", "Off"], ["NoRushOption", 5], ["Victory", "kingofthehill"],
                                 ["Sots", 8], ["SomeModOption", "enabled"]]
                                """, jsonMapper.writeValueAsString(List.of(
                new GameOption.Share(GameOption.Share.Known.SHARE_UNTIL_DEATH),
                new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.BALANCED_REVEAL_MIRRORED),
                new GameOption.NoRushOption(GameOption.NoRushOption.Off.INSTANCE),
                new GameOption.NoRushOption(new GameOption.NoRushOption.On(5)),
                new GameOption.Victory(new GameOption.Unknown("kingofthehill")),
                new GameOption.Other("Sots", new OptionValue.Int(8)),
                new GameOption.Other("SomeModOption", new OptionValue.Str("enabled")))), JSONCompareMode.STRICT);
    }

    private record GameOptionInput(
            String key,
            Object value
    ) {}

    /// Option values are only ever strings or ints on the wire.
    private static final List<GameOptionInput> INVALID_GAME_OPTIONS = List.of(
            new GameOptionInput("UnitCap", 1.5),
            new GameOptionInput("UnitCap", true),
            new GameOptionInput("UnitCap", 3_000_000_000L),
            new GameOptionInput("UnitCap", List.of(1000)),
            new GameOptionInput("UnitCap", Map.of("value", 1000)),
            // known keys, whose component types Jackson would otherwise coerce these values to
            new GameOptionInput("Title", true),
            new GameOptionInput("Title", 1.5),
            new GameOptionInput("Slots", 1.5),
            new GameOptionInput("Slots", List.of(8)),
            new GameOptionInput("Victory", true),
            new GameOptionInput("Victory", Map.of("value", "demoralization")),
            new GameOptionInput("CheatsEnabled", false),
            new GameOptionInput("NoRushOption", 1.5));

    @ParameterizedTest
    @FieldSource("INVALID_GAME_OPTIONS")
    void deserializeInvalidGameOptionAsInvalid(@SkipInject GameOptionInput gameOption) {
        assertThat(deserializeGameOption(gameOption.key(), gameOption.value()),
                   is(new GPGMessage.Invalid("GameOption", List.of(gameOption.key(), gameOption.value()))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UnitCap", "Victory", "Title"})
    void deserializeNullGameOptionValueAsInvalid(@SkipInject String key) {
        assertThat(deserializeGPGClient("""
                                        {"command": "GameOption", "target": "game", "args": ["%s", null]}
                                        """.formatted(key)), instanceOf(GPGMessage.Invalid.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ready", "Team"})
    void deserializeNullSlotOptionValueAsInvalid(@SkipInject String key) {
        assertThat(deserializeGPGClient("""
                                        {"command": "PlayerOption", "target": "game", "args": ["123456", "%s", null]}
                                        """.formatted(key)), instanceOf(GPGMessage.Invalid.class));
    }

    // ---- Slot options (PlayerOption / AIOption), per faf-re docs/GPGNET_MESSAGES.md "PlayerOption" ----

    private GPGMessage.Client deserializePlayerOption(String key, Object value) {
        return deserializeGPGClient(jsonMapper.writeValueAsString(
                Map.of("command", "PlayerOption", "target", "game", "args", List.of("123456", key, value))));
    }

    private GPGMessage.Client deserializeAIOption(String key, Object value) {
        return deserializeGPGClient(jsonMapper.writeValueAsString(
                Map.of("command", "AIOption", "target", "game", "args", List.of("AI: Adaptive", key, value))));
    }

    /// A slot key with the value as the lobby sends it, and the option it should map to.
    private record SlotOptionCase(
            String key,
            Object value,
            SlotOption<?> expected
    ) {}

    /// Valid slot options; their keys are matched case-insensitively.
    private static final List<SlotOptionCase> SLOT_OPTIONS = List.of(
            // every documented slot key
            new SlotOptionCase("Faction", 2, new SlotOption.Faction(2)),
            // slot-local index; the last means random
            new SlotOptionCase("Faction", 5, new SlotOption.Faction(5)),
            new SlotOptionCase("Color", 3, new SlotOption.Color(3)),
            new SlotOptionCase("PlayerColor", 3, new SlotOption.Color(3)),
            new SlotOptionCase("Team", 2, new SlotOption.Team(2)),
            // observers
            new SlotOptionCase("Team", -1, new SlotOption.Team(-1)),
            new SlotOptionCase("StartSpot", 4, new SlotOption.StartSpot(4)),
            // observers: -(observer index)
            new SlotOptionCase("StartSpot", -2, new SlotOption.StartSpot(-2)),
            new SlotOptionCase("Army", 1, new SlotOption.Army(1)),
            // slot fields are numbers or strings; numeric ones may arrive as text
            new SlotOptionCase("Team", "2", new SlotOption.Team(2)),
            new SlotOptionCase("Faction", "3", new SlotOption.Faction(3)));

    @ParameterizedTest
    @FieldSource("SLOT_OPTIONS")
    void deserializePlayerOptionKey(@SkipInject SlotOptionCase slotOption) {
        GPGMessage.PlayerOption expected = new GPGMessage.PlayerOption(123456, slotOption.expected());
        String key = slotOption.key();
        Object value = slotOption.value();
        assertThat(deserializePlayerOption(key, value), is(expected));
        assertThat(deserializePlayerOption(key, value.toString()), is(expected));
        assertThat(deserializePlayerOption(key.toLowerCase(Locale.ROOT), lowerCase(value)), is(expected));
        assertThat(deserializePlayerOption(key.toUpperCase(Locale.ROOT), upperCase(value)), is(expected));
    }

    @ParameterizedTest
    @FieldSource("SLOT_OPTIONS")
    void deserializeAIOptionKey(@SkipInject SlotOptionCase slotOption) {
        GPGMessage.AIOption expected = new GPGMessage.AIOption("AI: Adaptive", slotOption.expected());
        String key = slotOption.key();
        Object value = slotOption.value();
        assertThat(deserializeAIOption(key, value), is(expected));
        assertThat(deserializeAIOption(key.toLowerCase(Locale.ROOT), lowerCase(value)), is(expected));
        assertThat(deserializeAIOption(key.toUpperCase(Locale.ROOT), upperCase(value)), is(expected));
    }

    /// Unknown slot keys, including documented ones with no dedicated type, keep their raw key and value.
    private static final List<SlotOptionCase> UNKNOWN_SLOT_OPTIONS = List.of(
            new SlotOptionCase("Ready", 1, new SlotOption.Other("Ready", new OptionValue.Int(1))),
            new SlotOptionCase("PlayerName", "Player1",
                               new SlotOption.Other("PlayerName", new OptionValue.Str("Player1"))),
            new SlotOptionCase("Difficulty", 3, new SlotOption.Other("Difficulty", new OptionValue.Int(3))));

    @ParameterizedTest
    @FieldSource("UNKNOWN_SLOT_OPTIONS")
    void deserializePlayerOptionUnknownKey(@SkipInject SlotOptionCase slotOption) {
        assertThat(deserializePlayerOption(slotOption.key(), slotOption.value()),
                   is(new GPGMessage.PlayerOption(123456, slotOption.expected())));
    }

    @ParameterizedTest
    @FieldSource("UNKNOWN_SLOT_OPTIONS")
    void deserializeAIOptionUnknownKey(@SkipInject SlotOptionCase slotOption) {
        assertThat(deserializeAIOption(slotOption.key(), slotOption.value()),
                   is(new GPGMessage.AIOption("AI: Adaptive", slotOption.expected())));
    }

    @ParameterizedTest
    @FieldSource({"SLOT_OPTIONS", "UNKNOWN_SLOT_OPTIONS"})
    void serializedSlotOptionIsReadBack(@SkipInject SlotOptionCase slotOption) {
        SlotOption<?> option = slotOption.expected();
        assertThat(jsonMapper.readValue(jsonMapper.writeValueAsString(option), SlotOption.class), is(option));
    }

    // ---- GPG client messages checked field by field ----

    /// Wraps a JsonStats payload document in the GPG envelope, where it travels as a single string arg.
    private GPGMessage.Client deserializeGPGJsonStats(String payloadJson) {
        return deserializeGPGCommand("JsonStats", List.of(payloadJson));
    }

    @Test
    void deserializeGPGJsonStats() {
        // The example from the doc's JsonStats schema
        GPGMessage.Client message = deserializeGPGJsonStats("""
                                                            {
                                                            	"stats": [
                                                            		{
                                                            			"name": "Player1",
                                                            			"type": "Human",
                                                            			"faction": 1,
                                                            			"general": {
                                                            				"score": 5370,
                                                            				"lastupdatetick": 18240,
                                                            				"currentunits": 87,
                                                            				"currentcap": 1000,
                                                            				"kills": {
                                                            					"count": 11,
                                                            					"mass": 18483.28,
                                                            					"energy": 5002463
                                                            				},
                                                            				"built": {
                                                            					"count": 19,
                                                            					"mass": 532,
                                                            					"energy": 4160
                                                            				},
                                                            				"lost": {
                                                            					"count": 1,
                                                            					"mass": 18000,
                                                            					"energy": 5000000
                                                            				}
                                                            			},
                                                            			"units": {
                                                            				"land": {
                                                            					"kills": 3,
                                                            					"built": 12,
                                                            					"lost": 1
                                                            				},
                                                            				"cdr": {
                                                            					"kills": 1,
                                                            					"built": 0,
                                                            					"lost": 0
                                                            				},
                                                            				"sacu": {
                                                            					"kills": 0,
                                                            					"built": 0,
                                                            					"lost": 0
                                                            				}
                                                            			},
                                                            			"blueprints": {
                                                            				"uel0001": {
                                                            					"kills": 1,
                                                            					"built": 0,
                                                            					"lost": 0,
                                                            					"lowest_health": 4210.5
                                                            				}
                                                            			},
                                                            			"resources": {
                                                            				"massin": {
                                                            					"total": 1004.2,
                                                            					"rate": 0.8,
                                                            					"reclaimed": 120,
                                                            					"reclaimRate": 0
                                                            				},
                                                            				"massout": {
                                                            					"total": 950,
                                                            					"rate": 0.7,
                                                            					"excess": 12
                                                            				},
                                                            				"energyin": {
                                                            					"total": 10129.7,
                                                            					"rate": 4,
                                                            					"reclaimed": 0,
                                                            					"reclaimRate": 0
                                                            				},
                                                            				"energyout": {
                                                            					"total": 9800,
                                                            					"rate": 3.9,
                                                            					"excess": 300
                                                            				},
                                                            				"storage": {
                                                            					"storedMass": 54,
                                                            					"storedEnergy": 330,
                                                            					"maxMass": 650,
                                                            					"maxEnergy": 4000
                                                            				}
                                                            			}
                                                            		}
                                                            	]
                                                            }
                                                            """);

        JsonStatsPayload.ArmyStats expectedArmy = new JsonStatsPayload.ArmyStats("Player1",
                                                                                 JsonStatsPayload.BrainType.Known.HUMAN,
                                                                                 Faction.UEF, null,
                                                                                 new JsonStatsPayload.General(5370,
                                                                                                              18240, 87,
                                                                                                              1000,
                                                                                                              new JsonStatsPayload.CountMassEnergy(
                                                                                                                      11,
                                                                                                                      18483.28,
                                                                                                                      5002463.0),
                                                                                                              new JsonStatsPayload.CountMassEnergy(
                                                                                                                      19,
                                                                                                                      532.0,
                                                                                                                      4160.0),
                                                                                                              new JsonStatsPayload.CountMassEnergy(
                                                                                                                      1,
                                                                                                                      18000.0,
                                                                                                                      5000000.0)),
                                                                                 Map.of("land",
                                                                                        new JsonStatsPayload.KillsBuiltLost(
                                                                                                3, 12, 1), "cdr",
                                                                                        new JsonStatsPayload.KillsBuiltLost(
                                                                                                1, 0, 0), "sacu",
                                                                                        new JsonStatsPayload.KillsBuiltLost(
                                                                                                0, 0, 0)),
                                                                                 Map.of("uel0001",
                                                                                        new JsonStatsPayload.BlueprintStats(
                                                                                                1, 0, 0, 4210.5)),
                                                                                 new JsonStatsPayload.Resources(
                                                                                         new JsonStatsPayload.ResourceIn(
                                                                                                 1004.2, 0.8, 120.0,
                                                                                                 0.0),
                                                                                         new JsonStatsPayload.ResourceIn(
                                                                                                 10129.7, 4.0, 0.0,
                                                                                                 0.0),
                                                                                         new JsonStatsPayload.ResourceOut(
                                                                                                 950.0, 0.7, 12.0),
                                                                                         new JsonStatsPayload.ResourceOut(
                                                                                                 9800.0, 3.9, 300.0),
                                                                                         new JsonStatsPayload.Storage(
                                                                                                 54.0, 330.0, 650.0,
                                                                                                 4000.0)));

        assertThat(message, is(new GPGMessage.JsonStats(new JsonStatsPayload(List.of(expectedArmy)))));
    }

    @Test
    void deserializeGPGJsonStatsWithCivilianGapDefeatedAndAi() {
        // A civilian army between two players leaves a null; Defeated appears once an army is defeated;
        // blueprints is optional
        GPGMessage.Client message = deserializeGPGJsonStats("""
                                                            {
                                                            	"stats": [
                                                            		{
                                                            			"name": "Player1",
                                                            			"type": "Human",
                                                            			"faction": 4,
                                                            			"Defeated": -1,
                                                            			"general": {
                                                            				"score": 10
                                                            			},
                                                            			"units": {},
                                                            			"resources": {}
                                                            		},
                                                            		null,
                                                            		{
                                                            			"name": "AI: Adaptive",
                                                            			"type": "AI",
                                                            			"faction": 3,
                                                            			"general": {
                                                            				"score": 20
                                                            			},
                                                            			"units": {},
                                                            			"resources": {}
                                                            		}
                                                            	]
                                                            }
                                                            """);

        assertThat(message, instanceOf(GPGMessage.JsonStats.class));
        List<JsonStatsPayload.@Nullable ArmyStats> stats = ((GPGMessage.JsonStats) message).payload().stats();
        assertThat(stats.size(), is(3));
        assertThat(stats.getFirst(), notNullValue());
        assertThat(stats.getFirst().faction(), is(Faction.SERAPHIM));
        assertThat(stats.getFirst().defeated(), is(-1.0));
        assertThat(stats.getFirst().blueprints(), nullValue());
        assertThat(stats.get(1), nullValue());
        assertThat(stats.getLast(), notNullValue());
        assertThat(stats.getLast().type(), is(JsonStatsPayload.BrainType.Known.AI));
        assertThat(stats.getLast().faction(), is(Faction.CYBRAN));
        assertThat(stats.getLast().defeated(), nullValue());
    }

    @Test
    void deserializeGPGJsonStatsEmptyMapsAsArrays() {
        // The game's JSON encoder writes an empty Lua table as an empty array
        GPGMessage.Client message = deserializeGPGJsonStats("""
                                                            {
                                                            	"stats": [
                                                            		{
                                                            			"name": "Player1",
                                                            			"type": "Human",
                                                            			"faction": 1,
                                                            			"general": {},
                                                            			"units": [],
                                                            			"blueprints": [],
                                                            			"resources": {}
                                                            		}
                                                            	]
                                                            }""");

        assertThat(message, instanceOf(GPGMessage.JsonStats.class));
        JsonStatsPayload.ArmyStats armyStats = ((GPGMessage.JsonStats) message).payload().stats().getFirst();
        assertThat(armyStats, notNullValue());
        assertThat(armyStats.units(), is(Map.of()));
        assertThat(armyStats.blueprints(), is(Map.of()));
    }

    @Test
    void deserializeGPGJsonStatsUnknownBrainType() {
        GPGMessage.Client message = deserializeGPGJsonStats("""
                                                            {
                                                            	"stats": [
                                                            		{
                                                            			"name": "Player1",
                                                            			"type": "Spectator",
                                                            			"faction": 1,
                                                            			"general": {},
                                                            			"units": {},
                                                            			"resources": {}
                                                            		}
                                                            	]
                                                            }""");

        assertThat(message, instanceOf(GPGMessage.JsonStats.class));
        JsonStatsPayload.ArmyStats armyStats = ((GPGMessage.JsonStats) message).payload().stats().getFirst();
        assertThat(armyStats, notNullValue());
        assertThat(armyStats.type(), is(new JsonStatsPayload.BrainType.Unknown("Spectator")));
    }

    @Test
    void deserializeGPGJsonStatsIgnoresUnknownFields() {
        // Fields the doc doesn't list (e.g. from a newer game build) must not invalidate the stats
        GPGMessage.Client message = deserializeGPGJsonStats("""
                                                            {
                                                            	"version": 2,
                                                            	"stats": [
                                                            		{
                                                            			"name": "Player1",
                                                            			"type": "Human",
                                                            			"faction": 1,
                                                            			"team": 2,
                                                            			"general": {
                                                            				"score": 10,
                                                            				"apm": 120,
                                                            				"kills": {
                                                            					"count": 1,
                                                            					"mass": 2,
                                                            					"energy": 3,
                                                            					"bonus": 4
                                                            				}
                                                            			},
                                                            			"units": {
                                                            				"land": {
                                                            					"kills": 1,
                                                            					"built": 2,
                                                            					"lost": 3,
                                                            					"damage": 4
                                                            				}
                                                            			},
                                                            			"blueprints": {
                                                            				"uel0001": {
                                                            					"kills": 0,
                                                            					"built": 0,
                                                            					"lost": 0,
                                                            					"veterancy": 5
                                                            				}
                                                            			},
                                                            			"resources": {
                                                            				"massin": {
                                                            					"total": 1,
                                                            					"peak": 9
                                                            				},
                                                            				"storage": {
                                                            					"maxMass": 650,
                                                            					"minMass": 0
                                                            				},
                                                            				"reclaim": {}
                                                            			}
                                                            		}
                                                            	]
                                                            }
                                                            """);

        assertThat(message, instanceOf(GPGMessage.JsonStats.class));
        JsonStatsPayload.ArmyStats army = ((GPGMessage.JsonStats) message).payload().stats().getFirst();
        assertThat(army, notNullValue());
        assertThat(army.general().score(), is(10));
        assertThat(army.general().kills(), is(new JsonStatsPayload.CountMassEnergy(1, 2.0, 3.0)));
        assertThat(army.units(), is(Map.of("land", new JsonStatsPayload.KillsBuiltLost(1, 2, 3))));
        assertThat(army.blueprints(), is(Map.of("uel0001", new JsonStatsPayload.BlueprintStats(0, 0, 0, null))));
        assertThat(army.resources().massIn(), is(new JsonStatsPayload.ResourceIn(1.0, null, null, null)));
        assertThat(army.resources().storage(), is(new JsonStatsPayload.Storage(null, null, 650.0, null)));
    }

    @Test
    void deserializeGPGMessageWithoutTarget() {
        // target is optional in the Envelope schema
        assertThat(deserializeGPGClient("""
                                        {"command": "Chat", "args": ["gl hf"]}
                                        """), is(new GPGMessage.Chat("gl hf")));
    }

    // ---- GPG Unknown: commands with no registered subtype ----

    private static final List<GPGInvalidCase> GPG_UNKNOWN_COMMANDS = List.of(
            new GPGInvalidCase("RejoinOffer", List.of("123456", 7)),
            new GPGInvalidCase("SomethingNew", List.of()),
            // messages to the game (doc section 5) are not valid client messages
            new GPGInvalidCase("CreateLobby", List.of(0, 6112, "Player1", 123456, 1)));

    @ParameterizedTest
    @FieldSource("GPG_UNKNOWN_COMMANDS")
    void deserializeGPGUnrecognizedCommandAsUnknown(@SkipInject GPGInvalidCase command) {
        assertThat(deserializeGPGCommand(command.command(), command.args()),
                   is(new GPGMessage.Unknown(command.command(), command.args())));
    }

    // ---- GPG Invalid: known commands whose args do not fit ----

    private static final List<GPGInvalidCase> GPG_INVALID_ARGS = List.of(
            // non-numeric text for an int arg, or in an id list
            new GPGInvalidCase("Bottleneck", List.of("nothing", "a", "5,6,7", "6000.1")),
            new GPGInvalidCase("Bottleneck", List.of("data", "1", "5,x", "1.0")),
            // a string for an int arg
            new GPGInvalidCase("ClearSlot", List.of("three")),
            new GPGInvalidCase("Desync", List.of("beat", 1, "aa", "bb")),
            // a non-numeric PlayerOption owner id
            new GPGInvalidCase("PlayerOption", List.of("not-a-uid", "Faction", 2)),
            // a non-numeric value for a numeric slot key
            new GPGInvalidCase("PlayerOption", List.of("123456", "Team", "red")),
            new GPGInvalidCase("AIOption", List.of("AI: Adaptive", "Faction", "uef")),
            // slot values are only ever strings or ints on the wire
            new GPGInvalidCase("PlayerOption", List.of("123456", "Team", 1.5)),
            new GPGInvalidCase("AIOption", List.of("AI: Adaptive", "Ready", true)),
            new GPGInvalidCase("PlayerOption", List.of("123456", "Team", true)),
            new GPGInvalidCase("PlayerOption", List.of("123456", "Ready", List.of(1))),
            new GPGInvalidCase("AIOption", List.of("AI: Adaptive", "Faction", Map.of("value", 1))),
            // an unknown GameMods type, or an arg type that does not match it
            new GPGInvalidCase("GameMods", List.of("something", 1)),
            new GPGInvalidCase("GameMods", List.of("uids", 3)),
            new GPGInvalidCase("GameMods", List.of("activated", "3")),
            // IceMsg: a non-numeric receiver, the wrong arg count, or msg as an object rather than JSON text
            new GPGInvalidCase("IceMsg", List.of("player", CANDIDATES_MESSAGE)),
            new GPGInvalidCase("IceMsg", List.of(102)),
            new GPGInvalidCase("IceMsg", List.of(101, 102, CANDIDATES_MESSAGE)),
            new GPGInvalidCase("IceMsg", List.of(102, Map.of("srcId", 101, "destId", 102))),
            // JsonStats: malformed JSON, the wrong shape, or not a string
            new GPGInvalidCase("JsonStats", List.of("{\"stats\":[")),
            new GPGInvalidCase("JsonStats", List.of("{\"stats\":\"none\"}")),
            new GPGInvalidCase("JsonStats", List.of(5)),
            // OperationComplete: a time that is not HH:MM:SS
            new GPGInvalidCase("OperationComplete", List.of(1, 0, "soon")),
            new GPGInvalidCase("OperationComplete", List.of(1, 0, "25:00:00")),
            new GPGInvalidCase("OperationComplete", List.of(1, 0, 2537)),
            // GameResult text without a score, with a score that is not an int, or not text
            new GPGInvalidCase("GameResult", List.of(1, "victory")),
            new GPGInvalidCase("GameResult", List.of(1, "victory ten")),
            new GPGInvalidCase("GameResult", List.of(1, 10)),
            // too few args
            new GPGInvalidCase("GameResult", List.of(1)),
            new GPGInvalidCase("GameMods", List.of("activated")),
            // too many args
            new GPGInvalidCase("Chat", List.of("gl hf", "extra")),
            new GPGInvalidCase("GameMods", List.of("activated", 1, 2)),
            // args for a command that takes none
            new GPGInvalidCase("GameEnded", List.of(1)));

    @ParameterizedTest
    @FieldSource("GPG_INVALID_ARGS")
    void deserializeGPGInvalidArgsAsInvalid(@SkipInject GPGInvalidCase command) {
        assertThat(deserializeGPGCommand(command.command(), command.args()),
                   is(new GPGMessage.Invalid(command.command(), command.args())));
    }
    // ---- GPG Server messages ----

    /// A server message with the command and args it should be sent as.
    private record GPGServerCase(
            GPGMessage.Server message,
            String command,
            List<Object> args
    ) {}

    private static final List<GPGServerCase> GPG_SERVER_MESSAGES = List.of(
            new GPGServerCase(new GPGMessage.HostGame("test"), "HostGame", List.of("test")),
            // the lobby server sends the map's folder name; the game builds /maps/<name>/<name>_scenario.lua from it
            new GPGServerCase(new GPGMessage.HostGame("scmp_009"), "HostGame", List.of("scmp_009")),
            // [hostName, hostUid]; the ICE adapter puts its local endpoint for the host in front before the game sees it
            new GPGServerCase(new GPGMessage.JoinGame("HostPlayer", 654321), "JoinGame",
                              List.of("HostPlayer", 654321)),
            // [name, uid, offer]; the ICE adapter keeps offer and sends the game [endpoint, name, uid]
            new GPGServerCase(new GPGMessage.ConnectToPeer("OtherPlayer", 111111, true), "ConnectToPeer",
                              List.of("OtherPlayer", 111111, true)),
            new GPGServerCase(new GPGMessage.ConnectToPeer("OtherPlayer", 111111, false), "ConnectToPeer",
                              List.of("OtherPlayer", 111111, false)),
            new GPGServerCase(new GPGMessage.DisconnectFromPeer(111111), "DisconnectFromPeer", List.of(111111)),
            // relayed to the receiver as IceMsg [sender id, msg]; msg stays the CandidatesMessage text, not an object
            new GPGServerCase(new GPGMessage.IceMsg(101, CANDIDATES_MESSAGE), "IceMsg",
                              List.of(101, CANDIDATES_MESSAGE)));

    @ParameterizedTest
    @FieldSource("GPG_SERVER_MESSAGES")
    void serializeGPGServerMessage(@SkipInject GPGServerCase serverMessage) throws JSONException {
        String expected = jsonMapper.writeValueAsString(
                Map.of("command", serverMessage.command(), "target", "game", "args", serverMessage.args()));

        JSONAssert.assertEquals(expected, serializeGPGServer(serverMessage.message()), JSONCompareMode.STRICT);
    }

    @Test
    void serializeGameInfoListWithNulls() throws JSONException {
        GameInfo gameInfo = new GameInfo(6, "Coop Game", "host", GameType.PlayerControlled.COOP, 4, 0,
                                         GameVisibility.PUBLIC, false, GameStatus.PLAYING, "coop", "global",
                                         Map.of(), "scca_coop_e01.v0001", null, null, null, null, false, Map.of(),
                                         Set.of());

        String json = serializeGameServer(new GameMessage.GameInfoList(List.of(gameInfo)));

        JSONAssert.assertEquals("""
                                {
                                  "command": "game_info",
                                  "games": [
                                    {
                                      "command": "game_info",
                                      "uid": 6,
                                      "title": "Coop Game",
                                      "host": "host",
                                      "game_type": "coop",
                                      "max_players": 4,
                                      "num_players": 0,
                                      "visibility": "public",
                                      "password_protected": false,
                                      "state": "playing",
                                      "featured_mod": "coop",
                                      "rating_type": "global",
                                      "sim_mods": {},
                                      "mapname": "scca_coop_e01.v0001",
                                      "map_file_path": "maps/scca_coop_e01.v0001.zip",
                                      "hosted_at": null,
                                      "launched_at": null,
                                      "rating_min": null,
                                      "rating_max": null,
                                      "teams_ids": [],
                                      "teams": {},
                                      "enforce_rating_range": false
                                    }
                                  ]
                                }
                                """, json, JSONCompareMode.NON_EXTENSIBLE);
    }

    // ---- Enum wire formats; the switches have no default, so a new constant needs its wire value here ----

    @ParameterizedTest
    @EnumSource(GameStatus.class)
    void gameStatusSerializesToWireValue(@SkipInject GameStatus status) {
        String expected = switch (status) {
            case UNKNOWN -> "unknown";
            case PLAYING -> "playing";
            case OPEN -> "open";
            case CLOSED -> "closed";
        };
        assertThat(jsonMapper.writeValueAsString(status), is("\"" + expected + "\""));
    }

    @ParameterizedTest
    @EnumSource(GameVisibility.class)
    void gameVisibilityRoundTripsWireValue(@SkipInject GameVisibility visibility) {
        String expected = switch (visibility) {
            case PUBLIC -> "public";
            case PRIVATE -> "friends";
        };
        assertThat(jsonMapper.writeValueAsString(visibility), is("\"" + expected + "\""));
        assertThat(jsonMapper.readValue("\"" + expected + "\"", GameVisibility.class), is(visibility));
    }

    @ParameterizedTest
    @EnumSource(GameAccess.class)
    void gameAccessDeserializesFromWireValue(@SkipInject GameAccess access) {
        String value = switch (access) {
            case PUBLIC -> "public";
            case PASSWORD -> "password";
        };
        assertThat(jsonMapper.readValue("\"" + value + "\"", GameAccess.class), is(access));
    }

    /// The client reads init_mode as a number.
    @ParameterizedTest
    @EnumSource(LobbyMode.class)
    void lobbyModeSerializesToIndex(@SkipInject LobbyMode lobbyMode) {
        String expected = switch (lobbyMode) {
            case DEFAULT_LOBBY -> "0";
            case AUTO_LOBBY -> "1";
        };
        assertThat(jsonMapper.writeValueAsString(lobbyMode), is(expected));
    }

    @ParameterizedTest
    @EnumSource(GameType.PlayerControlled.class)
    void playerControlledGameTypeRoundTripsWireValue(@SkipInject GameType.PlayerControlled gameType) {
        String expected = switch (gameType) {
            case CUSTOM -> "custom";
            case COOP -> "coop";
        };
        assertThat(jsonMapper.writeValueAsString(gameType), is("\"" + expected + "\""));
        assertThat(jsonMapper.readValue("\"" + expected + "\"", GameType.class), is(gameType));
        assertThat(jsonMapper.readValue("\"" + expected.toUpperCase(Locale.ROOT) + "\"", GameType.class),
                   is(gameType));
    }

    /// Any other game type is one a service controls, such as the matchmaker queues, and keeps its name verbatim.
    @Test
    void serviceControlledGameTypeRoundTripsItsName() {
        GameType.ServiceControlled gameType = new GameType.ServiceControlled("tmm2v2");

        assertThat(jsonMapper.writeValueAsString(gameType), is("\"tmm2v2\""));
        assertThat(jsonMapper.readValue("\"tmm2v2\"", GameType.class), is(gameType));
    }

    // ---- Faction wire formats ----

    @ParameterizedTest
    @EnumSource(Faction.class)
    void factionSerializesToName(@SkipInject Faction faction) {
        assertThat(jsonMapper.writeValueAsString(faction), is("\"" + faction.faString() + "\""));
    }

    @ParameterizedTest
    @EnumSource(Faction.class)
    void factionDeserializesFromName(@SkipInject Faction faction) {
        assertThat(jsonMapper.readValue("\"" + faction.faString() + "\"", Faction.class), is(faction));
    }

    @ParameterizedTest
    @EnumSource(Faction.class)
    void factionDeserializesFromIndex(@SkipInject Faction faction) {
        assertThat(jsonMapper.readValue(String.valueOf(faction.faIndex()), Faction.class), is(faction));
    }
}
