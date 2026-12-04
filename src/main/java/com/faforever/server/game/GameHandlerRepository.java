package com.faforever.server.game;

import com.faforever.server.domain.GameEntity;
import com.faforever.server.domain.GameOutcome;
import com.faforever.server.domain.GamePlayerStatsEntity;
import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.LeaderboardRatingEntity;
import com.faforever.server.domain._LeaderboardRatingEntity;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameLaunchStats;
import com.faforever.server.game.dto.SlotHolder;
import com.faforever.server.game.dto.TeamResult;
import com.faforever.server.player.dto.LeaderboardRating;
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

@Repository
@Transactional
interface GameHandlerRepository {

    @Find(LeaderboardRatingEntity.class)
    @Select("leaderboardId")
    @Select("mean")
    @Select("deviation")
    Optional<LeaderboardRating> loadPlayerRating(@By(_LeaderboardRatingEntity.PLAYER_ID) int playerId, @By(_LeaderboardRatingEntity.LEADERBOARD_ID) int leaderboardId);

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

    @Query("update GameEntity e set e.endDateTime = :endInstant, e.validity = :newValidity where e.id = :gameId")
    @Transactional(Transactional.TxType.MANDATORY)
    void updateGameEndStats(int gameId, Instant endInstant, GameValidity newValidity);

    @Query("update GamePlayerStatsEntity e set e.scoreTime = :scoreTime, e.score = :score, e.outcome = :outcome where e.playerId = :playerId and e.game.id = :gameId")
    @Transactional(Transactional.TxType.MANDATORY)
    void updateGamePlayerOutcome(int playerId, int gameId, Instant scoreTime, int score, GameOutcome outcome);

    default void saveFinishStats(int gameId, Instant endInstant, GameValidity gameValidity,
                                 Collection<TeamResult> teamResults) {
        updateGameEndStats(gameId, endInstant, gameValidity);
        teamResults.stream()
                   .map(TeamResult::teamMemberResults)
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
