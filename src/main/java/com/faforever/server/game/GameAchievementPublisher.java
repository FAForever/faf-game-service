package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.dto.stat.TeamResult;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.service.Achievement;
import com.faforever.server.message.service.AchievementUpdate;
import com.faforever.server.message.service.EventUpdate;
import com.faforever.server.message.service.PlayerAchievementEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/// Publishes the achievement and event updates each player earned in a finished game, computed from the
/// [JsonStatsPayload] the game reported. Ported from the Python server's `GameStatsService`.
@ApplicationScoped
@Slf4j
class GameAchievementPublisher {

    private static final List<String> ACUS = List.of("ual0001", "url0001", "uel0001", "xsl0001");
    private static final List<String> ASFS = List.of("uaa0303", "ura0303", "uea0303", "xsa0303");
    private static final String MERCY = "daa0206";
    private static final String FIRE_BEETLE = "xrl0302";
    private static final String SALVATION = "xab2307";
    private static final String YOLONA_OSS = "xsb2401";
    private static final String PARAGON = "xab1401";
    private static final String ATLANTIS = "ues0401";
    private static final String TEMPEST = "uas0401";
    private static final String SCATHIS = "url0401";
    private static final String MAVOR = "ueb2401";
    private static final String CZAR = "uaa0310";
    private static final String AHWASSA = "xsa0402";
    private static final String YTHOTHA = "xsl0401";
    private static final String FATBOY = "uel0401";
    private static final String MONKEYLORD = "url0402";
    private static final String GALACTIC_COLOSSUS = "ual0401";
    private static final String SOUL_RIPPER = "ura0401";
    private static final String MEGALITH = "xrl0403";

    private final Emitter<AchievementUpdate> achievementUpdateEmitter;
    private final Emitter<EventUpdate> eventUpdateEmitter;

    GameAchievementPublisher(@Channel("achievement-update") Emitter<AchievementUpdate> achievementUpdateEmitter,
                             @Channel("event-update") Emitter<EventUpdate> eventUpdateEmitter) {
        this.achievementUpdateEmitter = achievementUpdateEmitter;
        this.eventUpdateEmitter = eventUpdateEmitter;
    }

    void onGameFinished(@Observes GameLifecycleEvent.Finished event) {
        try {
            publishUpdates(event.finishStats());
        } catch (RuntimeException e) {
            LOG.warn("Unable to publish achievements for game {}", event.gameId(), e);
        }
    }

    private void publishUpdates(GameFinishStats finishStats) {
        // Only valid games count, which leaves out single player games and games with cheats or AI players,
        // as the Python server did
        if (finishStats.outcomeStats().validity() != GameValidity.VALID) {
            LOG.debug("Ignoring stats of a game with validity {}", finishStats.outcomeStats().validity());
            return;
        }

        // Coop games are never valid (COOP_NOT_RANKED), so only non-coop games get here
        if (!(finishStats.outcomeStats() instanceof GameOutcomeStats.NonCoop(_, Set<TeamResult> teamResults))) {
            return;
        }

        Map<GamePlayerStats, JsonStatsPayload.ArmyStats> armyStats = finishStats.armyStats();

        List<Map.Entry<GamePlayerStats, JsonStatsPayload.ArmyStats>> humans = armyStats.entrySet()
                                                                                       .stream()
                                                                                       .filter(entry -> entry.getValue()
                                                                                                             .type() ==
                                                                                                        JsonStatsPayload.BrainType.Known.HUMAN)
                                                                                       .sorted(Comparator.comparingInt(
                                                                                               entry -> entry.getKey()
                                                                                                             .armyIndex()))
                                                                                       .toList();

        GamePlayerStats highestScorer = humans.stream()
                                              .filter(entry -> entry.getValue().general().score() != null &&
                                                               entry.getValue().general().score() > 0)
                                              .max(Comparator.<Map.Entry<GamePlayerStats, JsonStatsPayload.ArmyStats>, @Nullable Integer>comparing(
                                                                     entry -> entry.getValue().general().score(),
                                                                     Comparator.nullsFirst(Comparator.naturalOrder()))
                                                             .thenComparing(entry -> entry.getKey().armyIndex(),
                                                                            Comparator.reverseOrder()))
                                              .map(Map.Entry::getKey)
                                              .orElse(null);

        Map<SlotHolder.Occupied, TeamResult.Outcome> outcomes = teamResults.stream()
                                                                           .flatMap(
                                                                                   teamResult -> teamResult.armyResultsMap()
                                                                                                           .entrySet()
                                                                                                           .stream())
                                                                           .collect(Collectors.toMap(Map.Entry::getKey,
                                                                                                     entry -> entry.getValue()
                                                                                                                   .outcome(),
                                                                                                     (first, _) -> first));

        for (Map.Entry<GamePlayerStats, JsonStatsPayload.ArmyStats> entry : armyStats.entrySet()) {
            GamePlayerStats playerStats = entry.getKey();
            if (!(playerStats.slotHolder() instanceof SlotHolder.Player(int playerId))) {
                continue;
            }

            TeamResult.Outcome outcome = outcomes.getOrDefault(playerStats.slotHolder(), TeamResult.Outcome.UNKNOWN);
            if (outcome == TeamResult.Outcome.UNKNOWN) {
                LOG.warn("No army result available for player {}", playerId);
                continue;
            }

            PlayerUpdates updates = new PlayerUpdates(playerId);
            boolean survived = outcome == TeamResult.Outcome.VICTORY;
            boolean scoredHighest = playerStats.equals(highestScorer);
            computeUpdates(updates, entry.getValue(), survived, scoredHighest, humans.size());

            LOG.info("Updating {} achievements and recording {} events for player {}", updates.achievements.size(),
                     updates.events.size(), playerId);
            updates.achievements.forEach(achievementUpdateEmitter::send);
            updates.events.forEach(eventUpdateEmitter::send);
        }
    }

    private static void computeUpdates(PlayerUpdates updates, JsonStatsPayload.ArmyStats stats, boolean survived,
                                       boolean scoredHighest, int numberOfHumans) {
        Map<String, JsonStatsPayload.KillsBuiltLost> units = stats.units();
        Map<String, JsonStatsPayload.BlueprintStats> blueprints = Objects.requireNonNullElse(stats.blueprints(),
                                                                                             Map.of());

        if (survived) {
            updates.unlock(Achievement.FIRST_SUCCESS);
        }

        updates.increment(Achievement.NOVICE, 1);
        updates.increment(Achievement.JUNIOR, 1);
        updates.increment(Achievement.SENIOR, 1);
        updates.increment(Achievement.VETERAN, 1);
        updates.increment(Achievement.ADDICT, 1);

        factionPlayed(updates, stats, survived);
        categoryStats(updates, units, survived);

        int killedAcus = category(units, "cdr").kills();
        updates.increment(Achievement.DONT_MESS_WITH_ME, killedAcus);
        if (killedAcus >= 3 && survived) {
            updates.unlock(Achievement.HATTRICK);
        }

        updates.increment(Achievement.NO_MERCY, built(blueprints, MERCY));
        updates.increment(Achievement.DEADLY_BUGS, built(blueprints, FIRE_BEETLE));
        if (survived) {
            unlockIfBuilt(updates, blueprints, SALVATION, Achievement.RAINMAKER);
            unlockIfBuilt(updates, blueprints, YOLONA_OSS, Achievement.NUCLEAR_WAR);
            unlockIfBuilt(updates, blueprints, PARAGON, Achievement.SO_MUCH_RESOURCES);
        }
        updates.increment(Achievement.IT_AINT_A_CITY, built(blueprints, ATLANTIS));
        updates.increment(Achievement.STORMY_SEA, built(blueprints, TEMPEST));
        if (survived) {
            unlockIfBuilt(updates, blueprints, SCATHIS, Achievement.MAKE_IT_HAIL);
            unlockIfBuilt(updates, blueprints, MAVOR, Achievement.I_HAVE_A_CANON);
        }
        updates.increment(Achievement.DEATH_FROM_ABOVE, built(blueprints, CZAR));
        updates.increment(Achievement.ASS_WASHER, built(blueprints, AHWASSA));
        updates.increment(Achievement.ALIEN_INVASION, built(blueprints, YTHOTHA));
        updates.increment(Achievement.FATTER_IS_BETTER, built(blueprints, FATBOY));
        updates.increment(Achievement.ARACHNOLOGIST, built(blueprints, MONKEYLORD));
        updates.increment(Achievement.INCOMING_ROBOTS, built(blueprints, GALACTIC_COLOSSUS));
        updates.increment(Achievement.FLYING_DEATH, built(blueprints, SOUL_RIPPER));
        updates.increment(Achievement.HOLY_CRAB, built(blueprints, MEGALITH));
        updates.setStepsAtLeast(Achievement.WHAT_A_SWARM, ASFS.stream().mapToInt(asf -> built(blueprints, asf)).sum());
        updates.increment(Achievement.THE_TRANSPORTER, category(units, "transportation").built());
        updates.setStepsAtLeast(Achievement.WHO_NEEDS_SUPPORT, category(units, "sacu").built());

        boolean nearlyDeadAcu = ACUS.stream()
                                    .map(blueprints::get)
                                    .filter(Objects::nonNull)
                                    .mapToDouble(acu -> Objects.requireNonNullElse(acu.lowestHealth(), 0.0))
                                    .anyMatch(acuHealth -> acuHealth > 0 && acuHealth < 500);
        if (survived && nearlyDeadAcu) {
            updates.unlock(Achievement.THAT_WAS_CLOSE);
        }

        if (scoredHighest && numberOfHumans >= 8) {
            updates.unlock(Achievement.TOP_SCORE);
            updates.increment(Achievement.UNBEATABLE, 1);
        }
    }

    private static void factionPlayed(PlayerUpdates updates, JsonStatsPayload.ArmyStats stats, boolean survived) {
        switch (stats.faction()) {
            case AEON -> {
                updates.record(PlayerAchievementEvent.AEON_PLAYS, 1);
                if (survived) {
                    updates.record(PlayerAchievementEvent.AEON_WINS, 1);
                    updates.increment(Achievement.AURORA, 1);
                    updates.increment(Achievement.BLAZE, 1);
                    updates.increment(Achievement.SERENITY, 1);
                }
            }
            case CYBRAN -> {
                updates.record(PlayerAchievementEvent.CYBRAN_PLAYS, 1);
                if (survived) {
                    updates.record(PlayerAchievementEvent.CYBRAN_WINS, 1);
                    updates.increment(Achievement.MANTIS, 1);
                    updates.increment(Achievement.WAGNER, 1);
                    updates.increment(Achievement.TREBUCHET, 1);
                }
            }
            case UEF -> {
                updates.record(PlayerAchievementEvent.UEF_PLAYS, 1);
                if (survived) {
                    updates.record(PlayerAchievementEvent.UEF_WINS, 1);
                    updates.increment(Achievement.MA12_STRIKER, 1);
                    updates.increment(Achievement.RIPTIDE, 1);
                    updates.increment(Achievement.DEMOLISHER, 1);
                }
            }
            case SERAPHIM -> {
                updates.record(PlayerAchievementEvent.SERAPHIM_PLAYS, 1);
                if (survived) {
                    updates.record(PlayerAchievementEvent.SERAPHIM_WINS, 1);
                    updates.increment(Achievement.THAAM, 1);
                    updates.increment(Achievement.YENZYNE, 1);
                    updates.increment(Achievement.SUTHANUS, 1);
                }
            }
            case RANDOM, CIVILIAN -> {}
        }
    }

    private static void categoryStats(PlayerUpdates updates, Map<String, JsonStatsPayload.KillsBuiltLost> units,
                                      boolean survived) {
        JsonStatsPayload.KillsBuiltLost airKillsBuiltLost = category(units, "air");
        JsonStatsPayload.KillsBuiltLost landKillSBuiltLost = category(units, "land");
        JsonStatsPayload.KillsBuiltLost navyKillsBuiltLost = category(units, "naval");
        int builtAir = airKillsBuiltLost.built();
        int builtLand = landKillSBuiltLost.built();
        int builtNaval = navyKillsBuiltLost.built();
        JsonStatsPayload.KillsBuiltLost experimentalKillsBuiltLost = category(units, "experimental");
        int builtExperimentals = experimentalKillsBuiltLost.built();

        updates.record(PlayerAchievementEvent.BUILT_AIR_UNITS, builtAir);
        updates.record(PlayerAchievementEvent.LOST_AIR_UNITS, airKillsBuiltLost.lost());
        updates.record(PlayerAchievementEvent.BUILT_LAND_UNITS, builtLand);
        updates.record(PlayerAchievementEvent.LOST_LAND_UNITS, landKillSBuiltLost.lost());
        updates.record(PlayerAchievementEvent.BUILT_NAVAL_UNITS, builtNaval);
        updates.record(PlayerAchievementEvent.LOST_NAVAL_UNITS, navyKillsBuiltLost.lost());
        JsonStatsPayload.KillsBuiltLost commanderKillsBuiltLost = category(units, "cdr");
        updates.record(PlayerAchievementEvent.LOST_ACUS, commanderKillsBuiltLost.lost());
        JsonStatsPayload.KillsBuiltLost tech1KillsBuiltLost = category(units, "tech1");
        updates.record(PlayerAchievementEvent.BUILT_TECH_1_UNITS, tech1KillsBuiltLost.built());
        updates.record(PlayerAchievementEvent.LOST_TECH_1_UNITS, tech1KillsBuiltLost.lost());
        JsonStatsPayload.KillsBuiltLost tech2KillsBuiltLost = category(units, "tech2");
        updates.record(PlayerAchievementEvent.BUILT_TECH_2_UNITS, tech2KillsBuiltLost.built());
        updates.record(PlayerAchievementEvent.LOST_TECH_2_UNITS, tech2KillsBuiltLost.lost());
        JsonStatsPayload.KillsBuiltLost tech3KillsBuiltLost = category(units, "tech3");
        updates.record(PlayerAchievementEvent.BUILT_TECH_3_UNITS, tech3KillsBuiltLost.built());
        updates.record(PlayerAchievementEvent.LOST_TECH_3_UNITS, tech3KillsBuiltLost.lost());
        updates.record(PlayerAchievementEvent.BUILT_EXPERIMENTALS, builtExperimentals);
        updates.record(PlayerAchievementEvent.LOST_EXPERIMENTALS, experimentalKillsBuiltLost.lost());
        JsonStatsPayload.KillsBuiltLost engineerKillsBuiltLost = category(units, "engineer");
        updates.record(PlayerAchievementEvent.BUILT_ENGINEERS, engineerKillsBuiltLost.built());
        updates.record(PlayerAchievementEvent.LOST_ENGINEERS, engineerKillsBuiltLost.lost());

        if (!survived) {
            return;
        }

        if (builtAir > builtLand && builtAir > builtNaval) {
            updates.increment(Achievement.WRIGHT_BROTHER, 1);
            updates.increment(Achievement.WINGMAN, 1);
            updates.increment(Achievement.KING_OF_THE_SKIES, 1);
        } else if (builtLand > builtAir && builtLand > builtNaval) {
            updates.increment(Achievement.MILITIAMAN, 1);
            updates.increment(Achievement.GRENADIER, 1);
            updates.increment(Achievement.FIELD_MARSHAL, 1);
        } else if (builtNaval > builtLand && builtNaval > builtAir) {
            updates.increment(Achievement.LANDLUBBER, 1);
            updates.increment(Achievement.SEAMAN, 1);
            updates.increment(Achievement.ADMIRAL_OF_THE_FLEET, 1);
        }

        updates.increment(Achievement.DR_EVIL, builtExperimentals);
        if (builtExperimentals >= 3) {
            updates.increment(Achievement.TECHIE, 1);
            updates.increment(Achievement.I_LOVE_BIG_TOYS, 1);
            updates.increment(Achievement.EXPERIMENTALIST, 1);
        }
    }

    private static void unlockIfBuilt(PlayerUpdates updates, Map<String, JsonStatsPayload.BlueprintStats> blueprints,
                                      String blueprint, Achievement achievement) {
        if (built(blueprints, blueprint) > 0) {
            updates.unlock(achievement);
        }
    }

    private static JsonStatsPayload.KillsBuiltLost category(Map<String, JsonStatsPayload.KillsBuiltLost> units,
                                                            String category) {
        return units.getOrDefault(category, new JsonStatsPayload.KillsBuiltLost(0, 0, 0));
    }

    private static int built(Map<String, JsonStatsPayload.BlueprintStats> blueprints, String blueprint) {
        JsonStatsPayload.BlueprintStats stats = blueprints.get(blueprint);
        return stats == null ? 0 : stats.built();
    }

    private static final class PlayerUpdates {
        private final int playerId;
        private final List<AchievementUpdate> achievements = new ArrayList<>();
        private final List<EventUpdate> events = new ArrayList<>();

        private PlayerUpdates(int playerId) {
            this.playerId = playerId;
        }

        void unlock(Achievement achievement) {
            achievements.add(new AchievementUpdate.Unlock(playerId, achievement));
        }

        void increment(Achievement achievement, int steps) {
            if (steps > 0) {
                achievements.add(new AchievementUpdate.Increment(playerId, achievement, steps));
            }
        }

        void setStepsAtLeast(Achievement achievement, int steps) {
            if (steps > 0) {
                achievements.add(new AchievementUpdate.SetStepsAtLeast(playerId, achievement, steps));
            }
        }

        void record(PlayerAchievementEvent event, int count) {
            if (count > 0) {
                events.add(new EventUpdate(playerId, event.getId(), count));
            }
        }
    }
}
