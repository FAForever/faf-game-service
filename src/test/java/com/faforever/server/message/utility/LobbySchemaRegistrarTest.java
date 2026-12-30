package com.faforever.server.message.utility;

import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.client.dto.LobbyMode;
import com.faforever.server.message.service.LobbySchemaDetails;
import com.faforever.server.message.service.LobbySchemaDetails.Direction;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
public class LobbySchemaRegistrarTest {

    private static final SchemaRegistry SCHEMA_REGISTRY = SchemaRegistry.withDefaultDialect(
            SpecificationVersion.DRAFT_2020_12);

    @Inject
    LobbySchemaRegistrar lobbySchemaRegistrar;
    @Inject
    JsonMapper jsonMapper;

    @BeforeEach
    void setup() {
        lobbySchemaRegistrar.registerSchemasAndSendSchemas();
    }

    @Test
    void testRegisteredSchemas() {
        Set<String> registered = lobbySchemaRegistrar.getLobbySchemaDetails()
                                                     .stream()
                                                     .map(details -> key(details.direction(), details.route(),
                                                                         details.command()))
                                                     .collect(Collectors.toSet());

        assertEquals(Set.of(key(Direction.OUTBOUND, "game", "game_info"),
                            key(Direction.OUTBOUND, "game", "game_join_failed"),
                            key(Direction.OUTBOUND, "game", "game_host_failed"),
                            key(Direction.OUTBOUND, "game", "game_restore_failed"),
                            key(Direction.OUTBOUND, "game", "game_launch"), key(Direction.INBOUND, "game", "game_host"),
                            key(Direction.INBOUND, "game", "game_join"),
                            key(Direction.INBOUND, "game", "restore_game_session")), registered);
    }

    // ---- Inbound: game_host ----

    @Test
    void testGameHostWithAllFieldsIsValid() {
        assertValid(Direction.INBOUND, "game_host", """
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
    }

    @Test
    void testGameHostWithNullableFieldsNullIsValid() {
        assertValid(Direction.INBOUND, "game_host", """
                                                    {
                                                      "command": "game_host",
                                                      "request_id": "req-2",
                                                      "mapname": null,
                                                      "title": "Test Game",
                                                      "mod": null,
                                                                                          "options": null,
                                                                                          "version": null,
                                                      "access": "public",
                                                      "password": null,
                                                      "visibility": "public",
                                                      "rating_min": null,
                                                      "rating_max": null,
                                                      "enforce_rating_range": false
                                                    }
                                                    """);
    }

    @Test
    void testGameHostWithNullableFieldsAbsentIsValid() {
        assertValid(Direction.INBOUND, "game_host", """
                                                    {
                                                      "command": "game_host",
                                                      "request_id": "req-3",
                                                      "title": "Test Game",
                                                      "access": "public",
                                                      "visibility": "public",
                                                      "enforce_rating_range": false
                                                    }
                                                    """);
    }

    @Test
    void testGameHostWithPasswordAccessAndPublicVisibilityIsValid() {
        assertValid(Direction.INBOUND, "game_host", """
                                                    {
                                                      "command": "game_host",
                                                      "request_id": "req-4",
                                                      "title": "Test Game",
                                                      "options": [false],
                                                      "version": 1,
                                                      "access": "password",
                                                      "password": "secret",
                                                      "visibility": "public",
                                                      "enforce_rating_range": true
                                                    }
                                                    """);
    }

    @Test
    void testGameHostWithPublicAccessAndFriendsVisibilityIsValid() {
        assertValid(Direction.INBOUND, "game_host", """
                                                    {
                                                      "command": "game_host",
                                                      "request_id": "req-5",
                                                      "title": "Test Game",
                                                      "options": [],
                                                      "version": 0,
                                                      "access": "public",
                                                      "visibility": "friends",
                                                      "enforce_rating_range": false
                                                    }
                                                    """);
    }

    // ---- Inbound: game_join ----

    @Test
    void testGameJoinWithPasswordIsValid() {
        assertValid(Direction.INBOUND, "game_join", """
                                                    {"command": "game_join", "request_id": "req-6", "uid": 42, "password": "secret"}
                                                    """);
    }

    @Test
    void testGameJoinWithNullPasswordIsValid() {
        assertValid(Direction.INBOUND, "game_join", """
                                                    {"command": "game_join", "request_id": "req-7", "uid": 42, "password": null}
                                                    """);
    }

    @Test
    void testGameJoinWithoutPasswordIsValid() {
        assertValid(Direction.INBOUND, "game_join", """
                                                    {"command": "game_join", "request_id": "req-8", "uid": 42}
                                                    """);
    }

    // ---- Inbound: restore_game_session ----

    @Test
    void testRestoreGameSessionIsValid() {
        assertValid(Direction.INBOUND, "restore_game_session", """
                                                               {"command": "restore_game_session", "request_id": "req-9", "game_id": 42}
                                                               """);
    }

    // ---- Inbound: invalid game_host ----

    @Test
    void testGameHostWithoutCommandIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithWrongCommandIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_join",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithoutRequestIdIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithoutTitleIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithNullTitleIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": null,
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithoutAccessIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithUnknownAccessIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "private",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithoutVisibilityIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithUnknownVisibilityIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "private",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithoutEnforceRatingRangeIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public"
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithStringRatingMinIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "rating_min": "800",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithNonBooleanOptionsIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": ["yes"],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithUnknownPropertyIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "request_id": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false,
                                                        "max_players": 8
                                                      }
                                                      """);
    }

    @Test
    void testGameHostWithCamelCasePropertyIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_host", """
                                                      {
                                                        "command": "game_host",
                                                        "requestId": "req-1",
                                                        "title": "Test Game",
                                                        "options": [],
                                                        "version": 0,
                                                        "access": "public",
                                                        "visibility": "public",
                                                        "enforce_rating_range": false
                                                      }
                                                      """);
    }

    // ---- Inbound: invalid game_join ----

    @Test
    void testGameJoinWithWrongCommandIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_join", """
                                                      {"command": "game_host", "request_id": "req-1", "uid": 42}
                                                      """);
    }

    @Test
    void testGameJoinWithoutRequestIdIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_join", """
                                                      {"command": "game_join", "uid": 42}
                                                      """);
    }

    @Test
    void testGameJoinWithoutUidIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_join", """
                                                      {"command": "game_join", "request_id": "req-1"}
                                                      """);
    }

    @Test
    void testGameJoinWithNullUidIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_join", """
                                                      {"command": "game_join", "request_id": "req-1", "uid": null}
                                                      """);
    }

    @Test
    void testGameJoinWithStringUidIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_join", """
                                                      {"command": "game_join", "request_id": "req-1", "uid": "42"}
                                                      """);
    }

    @Test
    void testGameJoinWithGameIdInsteadOfUidIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_join", """
                                                      {"command": "game_join", "request_id": "req-1", "game_id": 42}
                                                      """);
    }

    @Test
    void testGameJoinWithNonStringPasswordIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_join", """
                                                      {"command": "game_join", "request_id": "req-1", "uid": 42, "password": 1234}
                                                      """);
    }

    @Test
    void testGameJoinWithUnknownPropertyIsInvalid() {
        assertInvalid(Direction.INBOUND, "game_join", """
                                                      {"command": "game_join", "request_id": "req-1", "uid": 42, "faction": "uef"}
                                                      """);
    }

    // ---- Inbound: invalid restore_game_session ----

    @Test
    void testRestoreGameSessionWithWrongCommandIsInvalid() {
        assertInvalid(Direction.INBOUND, "restore_game_session", """
                                                                 {"command": "game_join", "request_id": "req-1", "game_id": 42}
                                                                 """);
    }

    @Test
    void testRestoreGameSessionWithoutRequestIdIsInvalid() {
        assertInvalid(Direction.INBOUND, "restore_game_session", """
                                                                 {"command": "restore_game_session", "game_id": 42}
                                                                 """);
    }

    @Test
    void testRestoreGameSessionWithoutGameIdIsInvalid() {
        assertInvalid(Direction.INBOUND, "restore_game_session", """
                                                                 {"command": "restore_game_session", "request_id": "req-1"}
                                                                 """);
    }

    @Test
    void testRestoreGameSessionWithStringGameIdIsInvalid() {
        assertInvalid(Direction.INBOUND, "restore_game_session", """
                                                                 {"command": "restore_game_session", "request_id": "req-1", "game_id": "42"}
                                                                 """);
    }

    @Test
    void testRestoreGameSessionWithUidInsteadOfGameIdIsInvalid() {
        assertInvalid(Direction.INBOUND, "restore_game_session", """
                                                                 {"command": "restore_game_session", "request_id": "req-1", "uid": 42}
                                                                 """);
    }

    @Test
    void testRestoreGameSessionWithUnknownPropertyIsInvalid() {
        assertInvalid(Direction.INBOUND, "restore_game_session", """
                                                                 {"command": "restore_game_session", "request_id": "req-1", "game_id": 42, "password": "secret"}
                                                                 """);
    }

    // ---- Outbound: game_join_failed ----

    @Test
    void testGameJoinFailedIsValid() {
        assertValid(Direction.OUTBOUND, "game_join_failed", """
                                                            {"command": "game_join_failed", "reason": "Game is full", "uid": 42}
                                                            """);
    }

    // ---- Outbound: game_host_failed ----

    @Test
    void testGameHostFailedIsValid() {
        assertValid(Direction.OUTBOUND, "game_host_failed", """
                                                            {"command": "game_host_failed", "request_id": "1234", "reason": "title_empty"}
                                                            """);
    }

    @Test
    void testGameHostFailedWithUnknownPropertyIsInvalid() {
        assertInvalid(Direction.OUTBOUND, "game_host_failed", """
                                                              {"command": "game_host_failed", "request_id": "1234", "reason": "title_empty", "uid": 42}
                                                              """);
    }

    // ---- Outbound: game_restore_failed ----

    @Test
    void testGameRestoreFailedIsValid() {
        assertValid(Direction.OUTBOUND, "game_restore_failed", """
                                                               {"command": "game_restore_failed", "request_id": "1234", "reason": "game_not_found", "uid": 42}
                                                               """);
    }

    @Test
    void testGameRestoreFailedWithoutGameIdIsInvalid() {
        assertInvalid(Direction.OUTBOUND, "game_restore_failed", """
                                                                 {"command": "game_restore_failed", "request_id": "1234", "reason": "game_not_found"}
                                                                 """);
    }

    // ---- Outbound: game_launch ----

    @Test
    void testGameLaunchWithAllFieldsIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", """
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
                                                       """);
    }

    @Test
    void testGameLaunchWithNullableFieldsNullIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", """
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
                                                       """);
    }

    @Test
    void testGameLaunchWithNullableFieldsAbsentIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", """
                                                       {
                                                         "command": "game_launch",
                                                         "uid": 7,
                                                         "name": "Test Game",
                                                         "mod": "faf",
                                                         "init_mode": 0,
                                                         "game_type": "coop",
                                                         "rating_type": "global",
                                                         "mapname": "scmp_007",
                                                         "game_options": {},
                                                         "args": []
                                                       }
                                                       """);
    }

    @Test
    void testGameLaunchWithDefaultLobbyInitModeIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "custom", "uef"));
    }

    @Test
    void testGameLaunchWithAutoLobbyInitModeIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("1", "custom", "uef"));
    }

    @Test
    void testGameLaunchWithCustomGameTypeIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "custom", "uef"));
    }

    @Test
    void testGameLaunchWithCoopGameTypeIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "coop", "uef"));
    }

    @Test
    void testGameLaunchWithMatchmakerGameTypeIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "matchmaker", "uef"));
    }

    @Test
    void testGameLaunchWithArbitraryGameTypeIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "tournament", "uef"));
    }

    @Test
    void testGameLaunchWithUefFactionIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "custom", "uef"));
    }

    @Test
    void testGameLaunchWithAeonFactionIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "custom", "aeon"));
    }

    @Test
    void testGameLaunchWithCybranFactionIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "custom", "cybran"));
    }

    @Test
    void testGameLaunchWithSeraphimFactionIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "custom", "seraphim"));
    }

    @Test
    void testGameLaunchWithRandomFactionIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "custom", "random"));
    }

    @Test
    void testGameLaunchWithCivilianFactionIsValid() {
        assertValid(Direction.OUTBOUND, "game_launch", gameLaunch("0", "custom", "civilian"));
    }

    // ---- Outbound: game_info ----

    @Test
    void testGameInfoWithEmptyListIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", """
                                                     {"command": "game_info", "games": []}
                                                     """);
    }

    @Test
    void testGameInfoWithAllFieldsIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", """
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
                                                           "teams": {"1": ["test"]},
                                                           "enforce_rating_range": true
                                                         }
                                                       ]
                                                     }
                                                     """);
    }

    @Test
    void testGameInfoWithNullableFieldsNullIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", """
                                                     {
                                                       "command": "game_info",
                                                       "games": [
                                                         {
                                                           "command": "game_info",
                                                           "uid": 5,
                                                           "title": "Test Game",
                                                           "host": "host",
                                                           "game_type": "coop",
                                                           "max_players": 8,
                                                           "num_players": 0,
                                                           "visibility": "public",
                                                           "password_protected": false,
                                                           "state": "unknown",
                                                           "featured_mod": "faf",
                                                           "rating_type": "global",
                                                           "sim_mods": {},
                                                           "mapname": "scmp_007",
                                                           "map_file_path": "maps/scmp_007.zip",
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
                                                     """);
    }

    @Test
    void testGameInfoWithCustomGameTypeIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("custom", "public", "open"));
    }

    @Test
    void testGameInfoWithCoopGameTypeIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("coop", "public", "open"));
    }

    @Test
    void testGameInfoWithMatchmakerGameTypeIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("matchmaker", "public", "open"));
    }

    @Test
    void testGameInfoWithPublicVisibilityIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("custom", "public", "open"));
    }

    @Test
    void testGameInfoWithFriendsVisibilityIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("custom", "friends", "open"));
    }

    @Test
    void testGameInfoWithUnknownStateIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("custom", "public", "unknown"));
    }

    @Test
    void testGameInfoWithPlayingStateIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("custom", "public", "playing"));
    }

    @Test
    void testGameInfoWithOpenStateIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("custom", "public", "open"));
    }

    @Test
    void testGameInfoWithClosedStateIsValid() {
        assertValid(Direction.OUTBOUND, "game_info", gameInfo("custom", "public", "closed"));
    }

    // ---- Outbound: the application's own messages, serialized with its JsonMapper ----

    private static final GameInfo FULL_GAME_INFO = new GameInfo(5, "Test Game", "host",
                                                                GameType.PlayerControlled.CUSTOM, 8, 3,
                                                                GameVisibility.PRIVATE, true, GameStatus.OPEN, "faf",
                                                                "global", Map.of("uid-1", "Some Mod"), "scmp_007",
                                                                OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0,
                                                                                  ZoneOffset.UTC).toInstant(),
                                                                1767323045L, 800, 1200, true,
                                                                Map.of(1, Set.of("test"), 2, Set.of()),
                                                                Set.of(new GameInfo.Team(1, Set.of(2)),
                                                                       new GameInfo.Team(2, Set.of())));

    private static final List<GameMessage.Server> OUTBOUND_MESSAGES = Stream.<GameMessage.Server>concat(Stream.of(
            new GameMessage.GameInfoList(List.of()),
            new GameMessage.GameInfoList(List.of(FULL_GAME_INFO)),
            new GameMessage.GameInfoList(List.of(
                    minimalGameInfo(GameType.PlayerControlled.COOP, GameVisibility.PUBLIC, GameStatus.UNKNOWN),
                    minimalGameInfo(new GameType.ServiceControlled("matchmaker"), GameVisibility.PUBLIC,
                                    GameStatus.PLAYING),
                    minimalGameInfo(GameType.PlayerControlled.CUSTOM, GameVisibility.PRIVATE, GameStatus.CLOSED))),
            new GameMessage.GameJoinFailed("req-1", "Game is full", 42),
            new GameMessage.GameJoinFailed(null, "Game is full", 42),
            new GameMessage.GameHostFailed("req-1", "title_empty"),
            new GameMessage.GameRestoreFailed("req-1", "game_not_found", 42),
            new GameMessage.GameLaunchResponse(7, "Test Game", "faf", LobbyMode.AUTO_LOBBY,
                                               new GameType.ServiceControlled("matchmaker"), "ladder_1v1", "scmp_007",
                                               2, 2, Map.of("Share", "ShareUntilDeath"), 1, Faction.CYBRAN),
            new GameMessage.GameLaunchResponse(7, "Test Game", "faf", LobbyMode.DEFAULT_LOBBY,
                                               GameType.PlayerControlled.CUSTOM, "global", "scmp_007", null, null,
                                               Map.of(), null, null)), Arrays.stream(Faction.values()).map(
            faction -> new GameMessage.GameLaunchResponse(7, "Coop Game", "coop", LobbyMode.DEFAULT_LOBBY,
                                                          GameType.PlayerControlled.COOP, "global", "scca_coop_e01", 1,
                                                          null, Map.of(), 1, faction))).toList();

    @ParameterizedTest
    @FieldSource("OUTBOUND_MESSAGES")
    void testSerializedOutboundMessageMatchesSchema(@SkipInject GameMessage.Server message) {
        assertValid(Direction.OUTBOUND, commandOf(message), jsonMapper.writeValueAsString(message));
    }

    @Test
    void testEveryOutboundCommandHasSerializedMessage() {
        Set<String> registered = lobbySchemaRegistrar.getLobbySchemaDetails()
                                                     .stream()
                                                     .filter(details -> details.direction() == Direction.OUTBOUND)
                                                     .map(LobbySchemaDetails::command)
                                                     .collect(Collectors.toSet());
        Set<String> covered = OUTBOUND_MESSAGES.stream()
                                               .map(LobbySchemaRegistrarTest::commandOf)
                                               .collect(Collectors.toSet());

        assertEquals(registered, covered);
    }

    private static String commandOf(GameMessage.Server message) {
        return Arrays.stream(GameMessage.Server.class.getAnnotation(JsonSubTypes.class).value())
                     .filter(type -> type.value() == message.getClass())
                     .map(JsonSubTypes.Type::name)
                     .findFirst()
                     .orElseThrow(() -> new AssertionError("No @JsonSubTypes entry for " + message.getClass()));
    }

    private static GameInfo minimalGameInfo(GameType gameType, GameVisibility visibility, GameStatus state) {
        return new GameInfo(6, "Game", "host", gameType, 4, 0, visibility, false, state, "faf", "global", Map.of(),
                            "scmp_007", null, null, null, null, false, Map.of(), Set.of());
    }

    private static String gameLaunch(String initMode, String gameType, String faction) {
        return """
               {
                 "command": "game_launch",
                 "uid": 7,
                 "name": "Test Game",
                 "mod": "faf",
                 "init_mode": %s,
                 "game_type": "%s",
                 "rating_type": "global",
                 "mapname": "scmp_007",
                 "game_options": {},
                 "faction": "%s",
                 "args": []
               }
               """.formatted(initMode, gameType, faction);
    }

    private static String gameInfo(String gameType, String visibility, String state) {
        return """
               {
                 "command": "game_info",
                 "games": [
                   {
                     "command": "game_info",
                     "uid": 5,
                     "title": "Test Game",
                     "host": "host",
                     "game_type": "%s",
                     "max_players": 8,
                     "num_players": 1,
                     "visibility": "%s",
                     "password_protected": false,
                     "state": "%s",
                     "featured_mod": "faf",
                     "rating_type": "global",
                     "sim_mods": {},
                     "mapname": "scmp_007",
                     "map_file_path": "maps/scmp_007.zip",
                     "teams_ids": [{"team_id": 1, "player_ids": [2]}],
                     "teams": {"1": ["host"]},
                     "enforce_rating_range": false
                   }
                 ]
               }
               """.formatted(gameType, visibility, state);
    }

    private void assertValid(Direction direction, String command, String json) {
        Schema schema = getSchema(direction, "game", command);

        List<Error> errors = schema.validate(json, InputFormat.JSON);

        assertTrue(errors.isEmpty(), () -> "Schema validation failed: " + errors + "\nSchema: " + schema);
    }

    private void assertInvalid(Direction direction, String command, String json) {
        Schema schema = getSchema(direction, "game", command);

        List<Error> errors = schema.validate(json, InputFormat.JSON);

        assertFalse(errors.isEmpty(), () -> "Schema validation unexpectedly passed\nSchema: " + schema);
    }

    private Schema getSchema(Direction direction, String route, String command) {
        LobbySchemaDetails schemaDetails = lobbySchemaRegistrar.getLobbySchemaDetails()
                                                               .stream()
                                                               .filter(details -> details.direction() == direction)
                                                               .filter(details -> details.route().equals(route))
                                                               .filter(details -> details.command().equals(command))
                                                               .findFirst()
                                                               .orElseThrow(() -> new AssertionError(
                                                                       "No schema registered for " +
                                                                       key(direction, route, command)));
        return SCHEMA_REGISTRY.getSchema(schemaDetails.schema());
    }

    private static String key(Direction direction, String route, String command) {
        return direction + "/" + route + "/" + command;
    }
}
