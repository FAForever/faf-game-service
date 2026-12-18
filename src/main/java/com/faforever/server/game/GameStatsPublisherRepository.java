package com.faforever.server.game;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.GameEntity;
import com.faforever.server.domain.GameOutcome;
import com.faforever.server.domain.GamePlayerStatsEntity;
import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.TeamResult;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Save;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
        GameEntity gameEntity = new GameEntity(gameId, launchStats.title(), startInstant,
                                               details.featuredMod().id(), details.host().id(), launchStats.map().id(),
                                               launchStats.validity(), launchStats.victory());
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
    }

    @Query("update GameEntity e set e.endDateTime = :endInstant where e.id = :gameId")
    @Transactional(Transactional.TxType.MANDATORY)
    void updateGameEndTime(int gameId, Instant endInstant);

    @Query("update GameEntity e set e.validity = :newValidity where e.id = :gameId and e.validity = com.faforever.server.domain.GameValidity.VALID")
    @Transactional(Transactional.TxType.MANDATORY)
    void updateGameEndValidity(int gameId, GameValidity newValidity);

    @Query("update GamePlayerStatsEntity e set e.scoreTime = :scoreTime, e.score = :score, e.outcome = :outcome where e.playerId = :playerId and e.game.id = :gameId")
    @Transactional(Transactional.TxType.MANDATORY)
    void updateGamePlayerOutcome(int playerId, int gameId, Instant scoreTime, int score, GameOutcome outcome);

    default void saveFinishStats(int gameId, Instant endInstant, GameFinishStats finishStats) {
        updateGameEndTime(gameId, endInstant);
        if (finishStats.validity() != GameValidity.VALID) {
            updateGameEndValidity(gameId, finishStats.validity());
        }
        finishStats.teamResults().stream()
                   .map(TeamResult::armyResultsMap)
                   .map(Map::entrySet)
                   .flatMap(Collection::stream)
                   .forEach(armyResultEntry -> {
                       if (armyResultEntry.getKey() instanceof SlotHolder.Player(int playerId)) {
                           TeamResult.ArmyResult armyResult = armyResultEntry.getValue();
                           GameOutcome outcome = switch (armyResult.outcome()) {
                               case UNKNOWN -> GameOutcome.UNKNOWN;
                               case VICTORY -> GameOutcome.VICTORY;
                               case DEFEAT -> GameOutcome.DEFEAT;
                               case DRAW -> GameOutcome.DRAW;
                           };
                           updateGamePlayerOutcome(playerId, gameId, endInstant, armyResult.score(), outcome);
                       }
                   });

    }

}
