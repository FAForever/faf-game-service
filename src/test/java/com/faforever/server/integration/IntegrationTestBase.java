package com.faforever.server.integration;

import com.faforever.server.game.GameTestAccess;
import com.faforever.server.player.PlayerRegistryTestAccess;
import jakarta.inject.Inject;
import org.awaitility.core.ConditionFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

import static com.faforever.server.integration.ClientMessageCase.gpg;
import static com.faforever.server.integration.ClientMessageCase.hostGame;
import static com.faforever.server.integration.ClientMessageCase.joinGame;
import static org.awaitility.Awaitility.await;

/// Tagged `integration`, so `./gradlew test -PskipIntegrationTests` can leave the integration tests out.
///
/// The sessions, games and player game states stay in memory for the whole run, where the database cleanup can't reset
/// them. Open sessions with [#connect(int)]: after each test the base class closes every
/// game, frees every player and ends the sessions.
@Tag(IntegrationTestBase.TAG)
abstract class IntegrationTestBase {

    static final String TAG = "integration";

    static final String OUTBOUND = "outbound";

    // The fixed ids of db/integration-test-data.sql
    static final int HOST_ID = 100;
    static final String HOST_NAME = "host";
    static final int JOINER_ID = 101;
    static final String JOINER_NAME = "joiner";
    /// The host has marked this player as a foe.
    static final int FOE_ID = 102;
    static final String MAP = "test_map.v0001";
    static final int MAP_VERSION_ID = 100;
    static final int FAF_FEATURED_MOD_ID = 0;
    // Inserted by the faf-db migrations
    static final int LADDER_1V1_LEADERBOARD_ID = 2;
    static final int LADDER_1V1_FEATURED_MOD_ID = 6;
    static final int COOP_FEATURED_MOD_ID = 25;
    /// The coop mission of db/integration-test-data.sql, played on [#MAP].
    static final int COOP_MISSION_ID = 100;
    /// The ranked mod of db/integration-test-data.sql, never played yet.
    static final int TEST_MOD_ID = 100;
    static final String TEST_MOD_UID = "test-mod-uid";

    private static final AtomicLong SESSION_IDS = new AtomicLong(System.currentTimeMillis());

    @Inject
    RabbitMQTestClient rabbit;

    @Inject
    JsonMapper jsonMapper;

    @Inject
    TestDatabase testDatabase;

    @Inject
    PlayerRegistryTestAccess playerRegistry;

    @Inject
    GameTestAccess games;

    private final Map<Long, Integer> openSessions = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() {
        testDatabase.loadTestData();
        rabbit.clear();
    }

    @AfterEach
    void tearDown() {
        try {
            // Before the sessions end, so the games don't wait out the disconnect grace period
            games.reset();
            Map.copyOf(openSessions).forEach(this::disconnect);
            playerRegistry.sendDirtyGames();
        } finally {
            testDatabase.cleanUp();
        }
    }

    static ConditionFactory eventually() {
        return await().atMost(RabbitMQTestClient.TIMEOUT);
    }

    static long newSessionId() {
        return SESSION_IDS.incrementAndGet();
    }

    static String newRequestId() {
        return UUID.randomUUID().toString();
    }

    long connect(int playerId) {
        return openSession(playerId, "new");
    }

    private long openSession(int playerId, String state) {
        long sessionId = newSessionId();
        openSessions.put(sessionId, playerId);
        rabbit.publishToLobby("player.session.update", sessionState(playerId, sessionId, state));
        eventually().until(() -> playerRegistry.hasSession(sessionId));
        return sessionId;
    }

    void disconnect(long sessionId, int playerId) {
        rabbit.publishToLobby("player.session.update", sessionState(playerId, sessionId, "gone"));
        eventually().until(() -> !playerRegistry.hasSession(sessionId));
        openSessions.remove(sessionId);
    }

    static String sessionState(int playerId, long sessionId, String state) {
        String expiry = state.equals("gone") ? "" : ", \"seconds_to_expiry\": 300";
        return """
               {
                   "player_id": %d,
                   "session_id": %d,
                   "ip_address": "127.0.0.1",
                   "state": {"@type": "%s"%s}
               }
               """.formatted(playerId, sessionId, state, expiry);
    }

    void send(ClientMessageCase message, long sessionId, int playerId) {
        rabbit.publishToClient(message.routingKey(), inbound(sessionId, playerId, message.json()));
    }

    static String inbound(long sessionId, int playerId, String message) {
        return """
               {
                   "session_id": %d,
                   "player_id": %d,
                   "message": %s
               }
               """.formatted(sessionId, playerId, message);
    }

    /// @return the `message` of the next message for clients with `command` sent to `target`
    JsonNode nextOutbound(Predicate<JsonNode> target, String command) throws InterruptedException {
        return json(nextOutboundMessage(target, command)).path("message");
    }

    RabbitMQTestClient.Received nextOutboundMessage(Predicate<JsonNode> target, String command)
            throws InterruptedException {
        return nextOutboundMessage(target, command, _ -> true);
    }

    RabbitMQTestClient.Received nextOutboundMessage(Predicate<JsonNode> target, String command,
                                                    Predicate<JsonNode> message) throws InterruptedException {
        return rabbit.clientMessages().next(OUTBOUND, received -> {
            JsonNode body = json(received);
            JsonNode content = body.path("message");
            return content.path("command").asString("").equals(command) &&
                   target.test(body.path("target")) &&
                   message.test(content);
        });
    }

    /// Takes the next game listing for `target` that includes the game.
    ///
    /// @return the game's entry in the listing
    JsonNode nextGameInfo(Predicate<JsonNode> target, int gameId) throws InterruptedException {
        JsonNode games = json(nextOutboundMessage(target, "game_info", message -> gameEntry(message, gameId) != null))
                .path("message");
        JsonNode entry = gameEntry(games, gameId);
        if (entry == null) {
            throw new IllegalStateException("Matched game listing without the game");
        }
        return entry;
    }

    private static @Nullable JsonNode gameEntry(JsonNode gameInfoList, int gameId) {
        return gameInfoList.path("games").valueStream()
                           .filter(game -> game.path("uid").asInt() == gameId)
                           .findFirst()
                           .orElse(null);
    }

    JsonNode nextLobbyMessage(String routingKey, Predicate<JsonNode> filter) throws InterruptedException {
        return json(rabbit.lobbyMessages().next(routingKey, received -> filter.test(json(received))));
    }

    /// Matches the messages for other services about the game.
    static Predicate<JsonNode> forGame(int gameId) {
        return message -> message.path("game_id").asInt() == gameId;
    }

    static Predicate<JsonNode> forSession(long sessionId) {
        return target -> target.path("@type").asString("").equals("session") &&
                         target.path("session_id").asLong() == sessionId;
    }

    static Predicate<JsonNode> forAll() {
        return target -> target.path("@type").asString("").equals("all");
    }

    JsonNode json(RabbitMQTestClient.Received received) {
        return jsonMapper.readTree(received.body());
    }

    /// @return the number of slots recorded in the game's snapshot, or 0 if no snapshot is recorded
    int snapshotNumSlots(int gameId) {
        return testDatabase.gameSnapshot(gameId)
                           .map(snapshot -> snapshot.path("settings").path("num_slots").asInt(0))
                           .orElse(0);
    }

    /// @return the value of the game option recorded in the game's snapshot, or an empty string if it isn't recorded
    String snapshotOption(int gameId, String key) {
        return testDatabase.gameSnapshot(gameId).map(snapshot -> {
            for (JsonNode option : snapshot.path("settings").path("options")) {
                if (option.path("key").asString("").equalsIgnoreCase(key)) {
                    return option.path("value").asString("");
                }
            }
            return "";
        }).orElse("");
    }

    /// Hosts a game and waits for the host's launch response.
    ///
    /// @return the game id
    int host(long sessionId, int playerId) throws InterruptedException {
        return host(sessionId, playerId, "faf");
    }

    int host(long sessionId, int playerId, String featuredMod) throws InterruptedException {
        send(hostGame(newRequestId(), "Integration Game", MAP, null, featuredMod), sessionId, playerId);
        return nextOutbound(forSession(sessionId), "game_launch").path("uid").asInt();
    }

    /// Hosts a game and opens its lobby as the host's game does, so other players can join.
    ///
    /// @return the game id
    int hostLobby(long sessionId, int playerId) throws InterruptedException {
        return hostLobby(sessionId, playerId, "faf");
    }

    int hostLobby(long sessionId, int playerId, String featuredMod) throws InterruptedException {
        int gameId = host(sessionId, playerId, featuredMod);
        send(gpg("GameState", "Idle"), sessionId, playerId);
        send(gpg("GameState", "Lobby"), sessionId, playerId);
        nextOutbound(forSession(sessionId), "HostGame");
        return gameId;
    }

    /// Joins the game and opens the joiner's lobby, so the game connects the joiner to the host.
    void join(long sessionId, int playerId, int gameId) throws InterruptedException {
        send(joinGame(newRequestId(), gameId, null), sessionId, playerId);
        nextOutbound(forSession(sessionId), "game_launch");
        send(gpg("GameState", "Idle"), sessionId, playerId);
        send(gpg("GameState", "Lobby"), sessionId, playerId);
        nextOutbound(forSession(sessionId), "JoinGame");
    }

    static String lockRequest(String requestId, int playerId, String action) {
        String expiry = action.equals("acquire") ? ", \"seconds_to_expiry\": 60" : "";
        return """
               {
                   "request_id": "%s",
                   "player_id": %d,
                   "game_type": "matchmaker",
                   "action": {"@type": "%s"%s}
               }
               """.formatted(requestId, playerId, action, expiry);
    }

    /// A matchmaker 1v1 between the host, on team 2 at map position 1, and the joiner, on team 3 at map position 2.
    static String launchRequest(String requestId, long hostSessionId, long joinerSessionId) {
        return """
               {
                   "request_id": "%s",
                   "game_title": "Matchmaker Game",
                   "map_name": "%s",
                   "game_type": "matchmaker",
                   "game_options": {"Share": "ShareUntilDeath"},
                   "leaderboard_id": %d,
                   "featured_mod_id": %d,
                   "host_id": %d,
                   "player_launch_parameters": [
                       {"session_id": %d, "player_id": %d, "map_position": 1, "team": 2, "faction": "uef"},
                       {"session_id": %d, "player_id": %d, "map_position": 2, "team": 3, "faction": "cybran"}
                   ]
               }
               """.formatted(requestId, MAP, LADDER_1V1_LEADERBOARD_ID, LADDER_1V1_FEATURED_MOD_ID, HOST_ID,
                             hostSessionId, HOST_ID, joinerSessionId, JOINER_ID);
    }

    /// Sets the game up as the host's lobby does for a ranked looking two player game: two slots, the host in slot 1 on
    /// team 2 and the joiner in slot 2 on team 3, each with the army of their slot's number. Both players must be in the
    /// game's lobby.
    void setUpTwoPlayerGame(long hostSessionId) {
        // Before the player options, which are dropped for slots that don't exist yet
        send(gpg("GameOption", "Slots", 2), hostSessionId, HOST_ID);
        send(gpg("GameOption", "Victory", "demoralization"), hostSessionId, HOST_ID);
        assignSlot(hostSessionId, HOST_ID, 1, 2);
        assignSlot(hostSessionId, JOINER_ID, 2, 3);
    }

    /// Sets up [#setUpTwoPlayerGame(long)] with the options a coop game needs to be recorded on the coop leaderboard.
    void setUpCoopGame(long hostSessionId) {
        setUpTwoPlayerGame(hostSessionId);
        Map.of("Victory", "sandbox", "TeamSpawn", "fixed", "RevealCivilians", "No", "Difficulty", 3,
               "Expansion", "true", "AIReplacement", "Off", "FogOfWar", "explored", "CheatsEnabled", "false",
               "GameSpeed", "normal", "PrebuiltUnits", "Off")
           .forEach((key, value) -> send(gpg("GameOption", key, value), hostSessionId, HOST_ID));
        Map.of("NoRushOption", "Off", "RestrictedCategories", 0, "TeamLock", "locked", "Unranked", "No")
           .forEach((key, value) -> send(gpg("GameOption", key, value), hostSessionId, HOST_ID));
    }

    private void assignSlot(long hostSessionId, int playerId, int slot, int team) {
        send(gpg("PlayerOption", playerId, "StartSpot", slot), hostSessionId, HOST_ID);
        send(gpg("PlayerOption", playerId, "Team", team), hostSessionId, HOST_ID);
        send(gpg("PlayerOption", playerId, "Faction", 1), hostSessionId, HOST_ID);
        send(gpg("PlayerOption", playerId, "Color", slot), hostSessionId, HOST_ID);
        send(gpg("PlayerOption", playerId, "Army", slot), hostSessionId, HOST_ID);
    }
}
