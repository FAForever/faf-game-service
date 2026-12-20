package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.Achievement;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerAchievementEvent;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.message.client.dto.Faction;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.service.AchievementUpdate;
import com.faforever.server.message.service.EventUpdate;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@QuarkusComponentTest
class GameAchievementPublisherTest {

    private static final int GAME_ID = 101;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final GamePlayer PLAYER = new GamePlayer(2, "player");
    private static final Leaderboard GLOBAL = new Leaderboard(1, "global");
    private static final GamePlayerStats HOST_STATS = playerStats(HOST.id(), 1);
    private static final GamePlayerStats PLAYER_STATS = playerStats(PLAYER.id(), 2);
    private static final Map<String, JsonStatsPayload.KillsBuiltLost> NO_UNITS = Map.of();

    @Inject
    GameAchievementPublisher gameAchievementPublisher;

    @InjectMock
    Emitter<AchievementUpdate> achievementUpdateEmitter;
    @InjectMock
    Emitter<EventUpdate> eventUpdateEmitter;

    private static GamePlayerStats playerStats(int playerId, int army) {
        return new GamePlayerStats(new SlotHolder.Player(playerId), 1, army, army + 1, army, army);
    }

    private static final GameDetails DETAILS = new GameDetails(new Visibility.Public(Set.of()), null, GLOBAL,
                                                               GameType.PlayerControlled.CUSTOM,
                                                               new FeaturedMod(1, "faf"), HOST,
                                                               new RatingRange(false, null, null));

    private static JsonStatsPayload.ArmyStats armyStats(String name, JsonStatsPayload.BrainType type, Faction faction,
                                                        int score, Map<String, JsonStatsPayload.KillsBuiltLost> units,
                                                        Map<String, JsonStatsPayload.BlueprintStats> blueprints) {
        return new JsonStatsPayload.ArmyStats(name, type, faction, null,
                                              new JsonStatsPayload.General(score, 100, null, null, null, null, null),
                                              units, blueprints,
                                              new JsonStatsPayload.Resources(null, null, null, null, null));
    }

    private static JsonStatsPayload.ArmyStats human(String name, Faction faction, int score,
                                                    Map<String, JsonStatsPayload.KillsBuiltLost> units,
                                                    Map<String, JsonStatsPayload.BlueprintStats> blueprints) {
        return armyStats(name, JsonStatsPayload.BrainType.Known.HUMAN, faction, score, units, blueprints);
    }

    private static JsonStatsPayload.ArmyStats human(String name, int score) {
        return human(name, Faction.UEF, score, NO_UNITS, Map.of());
    }

    private static JsonStatsPayload.KillsBuiltLost built(int built) {
        return new JsonStatsPayload.KillsBuiltLost(0, built, 0);
    }

    private static JsonStatsPayload.BlueprintStats blueprintBuilt(int built, @Nullable Double lowestHealth) {
        return new JsonStatsPayload.BlueprintStats(0, built, 0, lowestHealth);
    }

    private static GameOutcomeStats.NonCoop outcomes(GameValidity validity,
                                                     Map<GamePlayerStats, TeamResult.Outcome> outcomes) {
        Map<SlotHolder.Occupied, TeamResult.ArmyResult> results = new HashMap<>();
        outcomes.forEach((stats, outcome) -> results.put(stats.slotHolder(), new TeamResult.ArmyResult(outcome, 0)));
        return new GameOutcomeStats.NonCoop(validity, Set.of(new TeamResult(results)));
    }

    private static GameOutcomeStats.NonCoop outcomes(Map<GamePlayerStats, TeamResult.Outcome> outcomes) {
        return outcomes(GameValidity.VALID, outcomes);
    }

    private static GameOutcomeStats.NonCoop hostWins() {
        return outcomes(Map.of(HOST_STATS, TeamResult.Outcome.VICTORY, PLAYER_STATS, TeamResult.Outcome.DEFEAT));
    }

    private void finish(GameOutcomeStats outcomeStats, Map<GamePlayerStats, JsonStatsPayload.ArmyStats> armyStats) {
        gameAchievementPublisher.onGameFinished(
                new GameLifecycleEvent.Finished(GAME_ID, DETAILS, Instant.EPOCH,
                                                new GameFinishStats(outcomeStats, armyStats)));
    }

    private List<AchievementUpdate> achievements(int playerId) {
        ArgumentCaptor<AchievementUpdate> captor = ArgumentCaptor.forClass(AchievementUpdate.class);
        verify(achievementUpdateEmitter, atLeast(0)).send(captor.capture());
        return captor.getAllValues().stream().filter(update -> update.playerId() == playerId).toList();
    }

    private List<EventUpdate> events(int playerId) {
        ArgumentCaptor<EventUpdate> captor = ArgumentCaptor.forClass(EventUpdate.class);
        verify(eventUpdateEmitter, atLeast(0)).send(captor.capture());
        return captor.getAllValues().stream().filter(update -> update.playerId() == playerId).toList();
    }

    private static AchievementUpdate increment(int playerId, Achievement achievement, int steps) {
        return new AchievementUpdate.Increment(playerId, achievement.getId(), steps);
    }

    private static AchievementUpdate unlock(int playerId, Achievement achievement) {
        return new AchievementUpdate.Unlock(playerId, achievement.getId());
    }

    @Test
    void testWinnerAndLoserGetTheirUpdates() {
        Map<String, JsonStatsPayload.KillsBuiltLost> units = Map.of("air", new JsonStatsPayload.KillsBuiltLost(0, 5, 2),
                                                                    "land", built(3),
                                                                    "experimental", built(3),
                                                                    "cdr",
                                                                    new JsonStatsPayload.KillsBuiltLost(1, 0, 0));
        finish(hostWins(), Map.of(HOST_STATS, human(HOST.name(), Faction.AEON, 100, units, Map.of()),
                                  PLAYER_STATS, human(PLAYER.name(), Faction.CYBRAN, 50, NO_UNITS, Map.of())));

        assertThat(achievements(HOST.id()), containsInAnyOrder(
                unlock(HOST.id(), Achievement.FIRST_SUCCESS),
                increment(HOST.id(), Achievement.NOVICE, 1),
                increment(HOST.id(), Achievement.JUNIOR, 1),
                increment(HOST.id(), Achievement.SENIOR, 1),
                increment(HOST.id(), Achievement.VETERAN, 1),
                increment(HOST.id(), Achievement.ADDICT, 1),
                increment(HOST.id(), Achievement.AURORA, 1),
                increment(HOST.id(), Achievement.BLAZE, 1),
                increment(HOST.id(), Achievement.SERENITY, 1),
                increment(HOST.id(), Achievement.WRIGHT_BROTHER, 1),
                increment(HOST.id(), Achievement.WINGMAN, 1),
                increment(HOST.id(), Achievement.KING_OF_THE_SKIES, 1),
                increment(HOST.id(), Achievement.DR_EVIL, 3),
                increment(HOST.id(), Achievement.TECHIE, 1),
                increment(HOST.id(), Achievement.I_LOVE_BIG_TOYS, 1),
                increment(HOST.id(), Achievement.EXPERIMENTALIST, 1),
                increment(HOST.id(), Achievement.DONT_MESS_WITH_ME, 1)));
        assertThat(events(HOST.id()), containsInAnyOrder(
                new EventUpdate(HOST.id(), PlayerAchievementEvent.AEON_PLAYS.getId(), 1),
                new EventUpdate(HOST.id(), PlayerAchievementEvent.AEON_WINS.getId(), 1),
                new EventUpdate(HOST.id(), PlayerAchievementEvent.BUILT_AIR_UNITS.getId(), 5),
                new EventUpdate(HOST.id(), PlayerAchievementEvent.LOST_AIR_UNITS.getId(), 2),
                new EventUpdate(HOST.id(), PlayerAchievementEvent.BUILT_LAND_UNITS.getId(), 3),
                new EventUpdate(HOST.id(), PlayerAchievementEvent.BUILT_EXPERIMENTALS.getId(), 3)));

        assertThat(achievements(PLAYER.id()), containsInAnyOrder(
                increment(PLAYER.id(), Achievement.NOVICE, 1),
                increment(PLAYER.id(), Achievement.JUNIOR, 1),
                increment(PLAYER.id(), Achievement.SENIOR, 1),
                increment(PLAYER.id(), Achievement.VETERAN, 1),
                increment(PLAYER.id(), Achievement.ADDICT, 1)));
        assertThat(events(PLAYER.id()), containsInAnyOrder(
                new EventUpdate(PLAYER.id(), PlayerAchievementEvent.CYBRAN_PLAYS.getId(), 1)));
    }

    @Test
    void testAnyWinUnlocksFirstSuccess() {
        finish(hostWins(), Map.of(HOST_STATS, human(HOST.name(), 10), PLAYER_STATS, human(PLAYER.name(), 5)));

        assertThat(achievements(HOST.id()), hasItem(unlock(HOST.id(), Achievement.FIRST_SUCCESS)));
        assertThat(achievements(PLAYER.id()), not(hasItem(unlock(PLAYER.id(), Achievement.FIRST_SUCCESS))));
    }

    @Test
    void testBlueprintAchievements() {
        Map<String, JsonStatsPayload.BlueprintStats> blueprints = Map.of(
                "xab2307", blueprintBuilt(1, null),
                "uel0401", blueprintBuilt(2, null),
                "uaa0303", blueprintBuilt(4, null),
                "uea0303", blueprintBuilt(6, null),
                "uel0001", blueprintBuilt(0, 300.0));
        Map<String, JsonStatsPayload.KillsBuiltLost> units = Map.of("transportation", built(2), "sacu", built(3));
        finish(hostWins(), Map.of(HOST_STATS, human(HOST.name(), Faction.UEF, 10, units, blueprints),
                                  PLAYER_STATS, human(PLAYER.name(), Faction.UEF, 5, units, blueprints)));

        assertThat(achievements(HOST.id()), hasItems(
                unlock(HOST.id(), Achievement.RAINMAKER),
                increment(HOST.id(), Achievement.FATTER_IS_BETTER, 2),
                new AchievementUpdate.SetStepsAtLeast(HOST.id(), Achievement.WHAT_A_SWARM.getId(), 10),
                increment(HOST.id(), Achievement.THE_TRANSPORTER, 2),
                new AchievementUpdate.SetStepsAtLeast(HOST.id(), Achievement.WHO_NEEDS_SUPPORT.getId(), 3),
                unlock(HOST.id(), Achievement.THAT_WAS_CLOSE)));
        // The loser builds the same, but only survivors unlock these
        List<AchievementUpdate> loserAchievements = achievements(PLAYER.id());
        assertThat(loserAchievements, hasItems(increment(PLAYER.id(), Achievement.FATTER_IS_BETTER, 2),
                                               new AchievementUpdate.SetStepsAtLeast(PLAYER.id(),
                                                                                     Achievement.WHAT_A_SWARM.getId(),
                                                                                     10)));
        assertThat(loserAchievements, not(hasItem(unlock(PLAYER.id(), Achievement.RAINMAKER))));
        assertThat(loserAchievements, not(hasItem(unlock(PLAYER.id(), Achievement.THAT_WAS_CLOSE))));
    }

    @Test
    void testHighestScorerOfEightHumansGetsTopScore() {
        Map<GamePlayerStats, JsonStatsPayload.ArmyStats> armyStats = new HashMap<>();
        Map<GamePlayerStats, TeamResult.Outcome> outcomes = new HashMap<>();
        IntStream.rangeClosed(1, 8).forEach(army -> {
            GamePlayerStats stats = playerStats(army, army);
            armyStats.put(stats, human("player" + army, army * 10));
            outcomes.put(stats, army % 2 == 0 ? TeamResult.Outcome.VICTORY : TeamResult.Outcome.DEFEAT);
        });
        finish(outcomes(outcomes), armyStats);

        assertThat(achievements(8), hasItems(unlock(8, Achievement.TOP_SCORE),
                                             increment(8, Achievement.UNBEATABLE, 1)));
        assertThat(achievements(7), not(hasItem(unlock(7, Achievement.TOP_SCORE))));
    }

    @Test
    void testHighestScorerOfFewerThanEightHumansDoesNotGetTopScore() {
        finish(hostWins(), Map.of(HOST_STATS, human(HOST.name(), 10), PLAYER_STATS, human(PLAYER.name(), 5)));

        assertThat(achievements(HOST.id()), not(hasItem(unlock(HOST.id(), Achievement.TOP_SCORE))));
    }

    @Test
    void testPlayerWithoutResultIsSkipped() {
        finish(outcomes(Map.of(HOST_STATS, TeamResult.Outcome.VICTORY, PLAYER_STATS, TeamResult.Outcome.UNKNOWN)),
               Map.of(HOST_STATS, human(HOST.name(), 10), PLAYER_STATS, human(PLAYER.name(), 5)));

        assertThat(achievements(HOST.id()), hasItem(increment(HOST.id(), Achievement.NOVICE, 1)));
        assertThat(achievements(PLAYER.id()), empty());
        assertThat(events(PLAYER.id()), empty());
    }

    @Test
    void testInvalidGamePublishesNothing() {
        finish(outcomes(GameValidity.CHEATS_ENABLED,
                        Map.of(HOST_STATS, TeamResult.Outcome.VICTORY, PLAYER_STATS, TeamResult.Outcome.DEFEAT)),
               Map.of(HOST_STATS, human(HOST.name(), 10), PLAYER_STATS, human(PLAYER.name(), 5)));

        verifyNoInteractions(achievementUpdateEmitter, eventUpdateEmitter);
    }

    @Test
    void testCoopGamePublishesNothing() {
        finish(new GameOutcomeStats.Coop(GameValidity.COOP_NOT_RANKED, "scmp_coop_001", 2, null),
               Map.of(HOST_STATS, human(HOST.name(), 10), PLAYER_STATS, human(PLAYER.name(), 5)));

        verifyNoInteractions(achievementUpdateEmitter, eventUpdateEmitter);
    }
}
