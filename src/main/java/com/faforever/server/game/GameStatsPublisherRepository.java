package com.faforever.server.game;

import com.faforever.server.domain.CoopLeaderboardEntity;
import com.faforever.server.domain.CoopMapEntity;
import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.GameDesyncEntity;
import com.faforever.server.domain.GameEntity;
import com.faforever.server.domain.GameOutcome;
import com.faforever.server.domain.GamePlayerStatsEntity;
import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.TeamkillEntity;
import com.faforever.server.domain._CoopMapEntity;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.GameOperationResult;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.TeamResult;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Save;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface GameStatsPublisherRepository {

    @Save
    @Transactional(Transactional.TxType.MANDATORY)
    GameEntity saveLaunchedGame(GameEntity game);

    @Insert
    @Transactional(Transactional.TxType.MANDATORY)
    void insertPlayerStats(List<GamePlayerStatsEntity> gamePlayerStats);

    default void saveLaunchStats(int gameId, Instant startInstant, GameLaunchStats launchStats, GameDetails details) {
        GameEntity gameEntity = new GameEntity(gameId, launchStats.title(), startInstant, details.featuredMod().id(),
                                               details.host().id(), launchStats.map().id(), launchStats.validity(),
                                               launchStats.victory());
        GameEntity savedGameEntity = saveLaunchedGame(gameEntity);
        List<GamePlayerStatsEntity> gamePlayerStatsEntities = launchStats.playerStats()
                                                                         .stream()
                                                                         .map(gamePlayerStats -> switch (gamePlayerStats.slotHolder()) {
                                                                             case SlotHolder.Player(int playerId) ->
                                                                                     new GamePlayerStatsEntity(
                                                                                             savedGameEntity, playerId,
                                                                                             false,
                                                                                             gamePlayerStats.factionIndex(),
                                                                                             gamePlayerStats.colorIndex(),
                                                                                             gamePlayerStats.teamIndex(),
                                                                                             gamePlayerStats.slot(), 0,
                                                                                             0, 0);
                                                                             case SlotHolder.AI _ -> null;
                                                                         })
                                                                         .filter(Objects::nonNull)
                                                                         .toList();
        insertPlayerStats(gamePlayerStatsEntities);
        if (!launchStats.simModUids().isEmpty()) {
            incrementModTimesPlayed(launchStats.simModUids());
        }
    }

    @Query("""
           update ModStatsEntity s set s.timesPlayed = s.timesPlayed + 1
           where s.modId in (select v.mod.id from ModVersionEntity v where v.uid in :uids)
           """)
    @Transactional(Transactional.TxType.MANDATORY)
    void incrementModTimesPlayed(Collection<String> uids);

    @Insert
    void insertTeamkill(TeamkillEntity teamkill);

    @Insert
    void insertDesync(GameDesyncEntity desync);

    @Query("update GameEntity e set e.endDateTime = :endInstant, e.validity = :validity where e.id = :gameId")
    @Transactional(Transactional.TxType.MANDATORY)
    void updateGameEndStats(int gameId, Instant endInstant, GameValidity validity);

    @Query("update GamePlayerStatsEntity e set e.scoreTime = :scoreTime, e.score = :score, e.outcome = :outcome where e.playerId = :playerId and e.game.id = :gameId")
    @Transactional(Transactional.TxType.MANDATORY)
    void updateGamePlayerOutcome(int playerId, int gameId, Instant scoreTime, int score, GameOutcome outcome);

    @Find(CoopMapEntity.class)
    @Select("id")
    @Transactional(Transactional.TxType.MANDATORY)
    Optional<Integer> findCoopMissionId(@By(_CoopMapEntity.FILENAME) String fileName);

    @Save
    @Transactional(Transactional.TxType.MANDATORY)
    void saveCoopLeaderboard(CoopLeaderboardEntity coopLeaderboardEntity);

    default void saveFinishStats(int gameId, Instant endInstant, GameFinishStats finishStats) {
        updateGameEndStats(gameId, endInstant, finishStats.outcomeStats().validity());
        switch (finishStats.outcomeStats()) {
            case GameOutcomeStats.NonCoop(_, Set<TeamResult> teamResults) -> teamResults.stream()
                                                                                        .map(TeamResult::armyResultsMap)
                                                                                        .map(Map::entrySet)
                                                                                        .flatMap(Collection::stream)
                                                                                        .forEach(
                                                                                                armyResultEntry -> saveArmyResult(
                                                                                                        gameId,
                                                                                                        endInstant,
                                                                                                        armyResultEntry.getKey(),
                                                                                                        armyResultEntry.getValue()));
            case GameOutcomeStats.Coop(_, String mapName, int numPlayers, GameOperationResult operationResult) -> {
                if (finishStats.outcomeStats().validity() != GameValidity.COOP_NOT_RANKED) {
                    return;
                }

                if (operationResult == null || !operationResult.primary()) {
                    return;
                }

                findCoopMissionId("maps/" + mapName + ".zip").map(
                                                                     missionId -> new CoopLeaderboardEntity(missionId, gameId, numPlayers,
                                                                                                            operationResult.secondary(), operationResult.time()))
                                                             .ifPresent(this::saveCoopLeaderboard);
            }
        }

    }

    private void saveArmyResult(int gameId, Instant endInstant, SlotHolder.Occupied slotHolder,
                                TeamResult.ArmyResult armyResult) {
        if (slotHolder instanceof SlotHolder.Player(
                int playerId
        )) {
            GameOutcome outcome = switch (armyResult.outcome()) {
                case UNKNOWN -> GameOutcome.UNKNOWN;
                case VICTORY -> GameOutcome.VICTORY;
                case DEFEAT -> GameOutcome.DEFEAT;
                case DRAW -> GameOutcome.DRAW;
            };
            updateGamePlayerOutcome(playerId, gameId, endInstant, armyResult.score(), outcome);
        }
    }

}
