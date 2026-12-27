package com.faforever.server.game;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerConnectionStage;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.stat.GameOperationResult;
import com.faforever.server.jackson.JacksonCustomizer;
import com.faforever.server.message.client.GameOption;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.OptionValue;
import com.faforever.server.message.client.dto.SlotOption;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.faforever.server.testutil.DtoCreator.slotOption;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

/// Pins the JSON format of [GameSnapshot] version [GameSnapshotRecorder#FORMAT_VERSION]. The next release restores the
/// snapshots this one writes, so when this test fails either keep the format readable or raise the format version.
@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class GameSnapshotSerializationTest {

    static final GameSnapshot SNAPSHOT = new GameSnapshot(101, GameHandlerState.LIVE,
                                                          Instant.parse("2026-12-16T10:00:00Z"),
                                                          Instant.parse("2026-12-16T10:05:00Z"),
                                                          new GameSnapshot.Details(true, Set.of(5), "secret",
                                                                                   new Leaderboard(1, "global"),
                                                                                   "custom", new FeaturedMod(0, "faf"),
                                                                                   new GamePlayer(1, "host"),
                                                                                   new RatingRange(true, 500, null)),
                                                          List.of(new GameSnapshot.Player(new GamePlayer(1, "host"), 10,
                                                                                          PlayerConnectionStage.JOINED)),
                                                          new GameSnapshot.Settings("Title", "scmp_007.v0001",
                                                                                    4,
                                                                                    List.of(new GameOption.Victory(
                                                                                                    GameOption.Victory.Known.DEMORALIZATION),
                                                                                            new GameOption.Other(
                                                                                                    "Timeouts",
                                                                                                    new OptionValue.Int(
                                                                                                            3))),
                                                                                    List.of(slotOption(1,
                                                                                                       new SlotOption.StartSpot(
                                                                                                               1)),
                                                                                            slotOption("AL",
                                                                                                       new SlotOption.Other(
                                                                                                               "Ready",
                                                                                                               new OptionValue.Str(
                                                                                                                       "yes")))),
                                                                                    List.of(new GamePlayer(1, "test")),
                                                                                    List.of(new GameSnapshot.Mod(
                                                                                                    "uid-1", "Mod", true),
                                                                                            new GameSnapshot.Mod(
                                                                                                    "uid-2", null,
                                                                                                    false))),
                                                          new GameSnapshot.Results(3, Set.of(1),
                                                                                   List.of(new GameSnapshot.ReportedOperation(
                                                                                           1,
                                                                                           new GameOperationResult(true,
                                                                                                                   false,
                                                                                                                   LocalTime.of(
                                                                                                                           0,
                                                                                                                           42,
                                                                                                                           17)))),
                                                                                   List.of(new GameSnapshot.ReportedResult(
                                                                                           1, 1, "VICTORY", 10,
                                                                                           List.of("recall"))),
                                                                                   List.of(new GameSnapshot.ReportedStats(
                                                                                           "host", 1, armyStats("host",
                                                                                                                JsonStatsPayload.BrainType.Known.HUMAN))),
                                                                                   true),
                                                          List.of(new GameSnapshot.PeerConnections(1, Set.of(2))));

    static JsonStatsPayload.ArmyStats armyStats(String name, JsonStatsPayload.BrainType type) {
        return new JsonStatsPayload.ArmyStats(name, type, Faction.AEON, 915.0,
                                              new JsonStatsPayload.General(5370, 900, 12, 1000,
                                                                           new JsonStatsPayload.CountMassEnergy(3,
                                                                                                                120.5,
                                                                                                                null),
                                                                           null, null),
                                              Map.of("land", new JsonStatsPayload.KillsBuiltLost(3, 4, 5)),
                                              Map.of("uel0001", new JsonStatsPayload.BlueprintStats(1, 1, 0, 0.25)),
                                              new JsonStatsPayload.Resources(
                                                      new JsonStatsPayload.ResourceIn(100.0, 1.5, 20.0, 0.5), null,
                                                      new JsonStatsPayload.ResourceOut(90.0, 1.4, 0.0), null,
                                                      new JsonStatsPayload.Storage(10.0, null, 650.0, null)));
    }

    static final String JSON = """
                               {
                                 "game_id": 101,
                                 "state": "LIVE",
                                 "hosted_at": "2026-12-16T10:00:00Z",
                                 "launched_at": "2026-12-16T10:05:00Z",
                                 "details": {
                                   "friends_only": true,
                                   "visibility_player_ids": [5],
                                   "password": "secret",
                                   "leaderboard": {"id": 1, "technical_name": "global"},
                                   "game_type": "custom",
                                   "featured_mod": {"id": 0, "technical_name": "faf"},
                                   "host": {"id": 1, "name": "host"},
                                   "rating_range": {"enforce": true, "min": 500, "max": null}
                                 },
                                 "players": [
                                   {"player": {"id": 1, "name": "host"}, "session_id": 10, "stage": "JOINED"}
                                 ],
                                 "settings": {
                                   "title": "Title",
                                   "map_folder_name": "scmp_007.v0001",
                                   "num_slots": 4,
                                   "options": [
                                     ["Victory", "DEMORALIZATION"],
                                     ["Timeouts", 3]
                                    ],
                                   "slot_options": [
                                     {
                                       "slot_holder": {"@type": "Player", "player_id": 1},
                                       "option": ["StartSpot", 1]
                                     },
                                     {
                                       "slot_holder": {"@type": "AI", "name": "AL"},
                                       "option": ["Ready", "yes"]
                                     }
                                   ],
                                   "registered_players":  [
                                     {"id": 1, "name": "test"}
                                   ],
                                   "sim_mods": [
                                     {"uid": "uid-1", "name": "Mod", "ranked": true},
                                     {"uid": "uid-2", "name": null, "ranked": false}
                                   ]
                                 },
                                 "results": {
                                   "desyncs": 3,
                                   "desync_reporters": [1],
                                   "reported_operations": [
                                     {
                                       "player_id": 1,
                                       "operation_result": {"primary": true, "secondary": false, "time": "00:42:17"}
                                     }
                                   ],
                                   "reported_results": [
                                     {"army": 1, "player_id": 1, "outcome": "VICTORY", "score": 10, "metadata": ["recall"]}
                                   ],
                                   "reported_stats": [
                                     {
                                       "army_name": "host",
                                       "player_id": 1,
                                       "army_stats": {
                                         "name": "host",
                                         "type": "HUMAN",
                                         "faction": "aeon",
                                         "Defeated": 915.0,
                                         "general": {
                                           "score": 5370,
                                           "lastupdatetick": 900,
                                           "currentunits": 12,
                                           "currentcap": 1000,
                                           "kills": {"count": 3, "mass": 120.5, "energy": null},
                                           "built": null,
                                           "lost": null
                                         },
                                         "units": {"land": {"kills": 3, "built": 4, "lost": 5}},
                                         "blueprints": {"uel0001": {"kills": 1, "built": 1, "lost": 0, "lowest_health": 0.25}},
                                         "resources": {
                                           "massin": {"total": 100.0, "rate": 1.5, "reclaimed": 20.0, "reclaimRate": 0.5},
                                           "energyin": null,
                                           "massout": {"total": 90.0, "rate": 1.4, "excess": 0.0},
                                           "energyout": null,
                                           "storage": {"storedMass": 10.0, "storedEnergy": null, "maxMass": 650.0, "maxEnergy": null}
                                         }
                                       }
                                     }
                                   ],
                                   "rating_enforced": true
                                 },
                                 "peer_connections": [
                                   {"player_id": 1, "established_peer_ids": [2]}
                                 ]
                               }
                               """;

    @Inject
    JsonMapper jsonMapper;

    @Test
    void testSerialize() throws JSONException {
        JSONAssert.assertEquals(JSON, jsonMapper.writeValueAsString(SNAPSHOT), true);
    }

    @Test
    void testDeserialize() {
        assertThat(jsonMapper.readValue(JSON, GameSnapshot.class), equalTo(SNAPSHOT));
    }

    /// Stats with a brain type the server doesn't know must still restore, or the whole game is lost.
    @Test
    void testUnknownBrainTypeRoundTrips() {
        GameSnapshot.ReportedStats reportedStats = new GameSnapshot.ReportedStats("spectator", 1, armyStats("spectator",
                                                                                                            new JsonStatsPayload.BrainType.Unknown(
                                                                                                                    "Spectator")));

        String json = jsonMapper.writeValueAsString(reportedStats);

        assertThat(jsonMapper.readValue(json, GameSnapshot.ReportedStats.class), equalTo(reportedStats));
    }

    @Test
    void testOperationTimeRoundTrips() {
        GameSnapshot.ReportedOperation reportedOperation = new GameSnapshot.ReportedOperation(1,
                                                                                              new GameOperationResult(
                                                                                                      true, true,
                                                                                                      LocalTime.of(1, 2,
                                                                                                                   3)));

        String json = jsonMapper.writeValueAsString(reportedOperation);

        assertThat(jsonMapper.readValue(json, GameSnapshot.ReportedOperation.class), equalTo(reportedOperation));
    }
}
