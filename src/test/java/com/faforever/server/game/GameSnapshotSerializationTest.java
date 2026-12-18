package com.faforever.server.game;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.jackson.JacksonCustomizer;
import io.quarkus.jackson.runtime.JsonMapperProducer;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;

/// Pins the JSON format of [GameSnapshot] version [GameSnapshotRecorder#FORMAT_VERSION]. The next release restores the
/// snapshots this one writes, so when this test fails either keep the format readable or raise the format version.
@QuarkusComponentTest({JsonMapperProducer.class, JacksonCustomizer.class})
class GameSnapshotSerializationTest {

    static final GameSnapshot SNAPSHOT = new GameSnapshot(
            101, GameHandler.State.LIVE, Instant.parse("2026-12-16T10:00:00Z"),
            Instant.parse("2026-12-16T10:05:00Z"),
            new GameSnapshot.Details(true, Set.of(5), "secret", new Leaderboard(1, "global"), "custom",
                                     new FeaturedMod(0, "faf"), new GamePlayer(1, "host"),
                                     new RatingRange(true, 500, null)),
            List.of(new GameSnapshot.Player(new GamePlayer(1, "host"), 10, GameHandler.Stage.JOINED)),
            new GameSnapshot.Settings("Title", "scmp_007.v0001",
                                      Map.of("Victory", "DEMORALIZATION", "Timeouts", "3"),
                                      List.of(new GameSnapshot.Slot(1, new GameSnapshot.Holder(1, null)),
                                              new GameSnapshot.Slot(2, new GameSnapshot.Holder(null, "AI: Rufus")),
                                              new GameSnapshot.Slot(3, new GameSnapshot.Holder(null, null))),
                                      List.of(new GameSnapshot.Occupant(new GameSnapshot.Holder(1, null), 1, 2, 1, 1,
                                                                        2)),
                                      List.of(new GameSnapshot.Mod("uid-1", "Mod", true),
                                              new GameSnapshot.Mod("uid-2", null, false))),
            new GameSnapshot.Results(3, List.of(new GameSnapshot.ReportedResult(1, 1, "VICTORY", 10,
                                                                                List.of("recall")))));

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
                                   "options": {"Victory": "DEMORALIZATION", "Timeouts": "3"},
                                   "slots": [
                                     {"slot": 1, "holder": {"player_id": 1, "ai": null}},
                                     {"slot": 2, "holder": {"player_id": null, "ai": "AI: Rufus"}},
                                     {"slot": 3, "holder": {"player_id": null, "ai": null}}
                                   ],
                                   "occupants": [
                                     {
                                       "holder": {"player_id": 1, "ai": null},
                                       "slot": 1, "team": 2, "color": 1, "army": 1, "faction": 2
                                     }
                                   ],
                                   "sim_mods": [
                                     {"uid": "uid-1", "name": "Mod", "ranked": true},
                                     {"uid": "uid-2", "name": null, "ranked": false}
                                   ]
                                 },
                                 "results": {
                                   "desyncs": 3,
                                   "reported": [
                                     {"army": 1, "player_id": 1, "outcome": "VICTORY", "score": 10, "metadata": ["recall"]}
                                   ]
                                 }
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
}
