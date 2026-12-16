package com.faforever.server.player;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.LeaderboardRatingEntity;
import com.faforever.server.domain._LeaderboardRatingEntity;
import com.faforever.server.player.dto.LeaderboardRating;
import com.faforever.server.player.dto.PlayerLeaderboardRating;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface PlayerTrackerRepository {

    @Query("""
           select new Player(p.id, p.name)
           from PlayerEntity p
           where p.id = :playerId
           """)
    Optional<Player> loadPlayer(int playerId);

    @Query("""
           select new PlayerLeaderboardRating(lr.playerId, new com.faforever.server.player.dto.LeaderboardRating(lr.leaderboardId, lr.mean, lr.deviation))
           from LeaderboardRatingEntity lr
           where lr.playerId in :playerIds and lr.updateTime >= :timeCutoff
           """)
    List<PlayerLeaderboardRating> loadUpdatedLeaderboardRatings(Collection<Integer> playerIds, Instant timeCutoff);

    @Find(LeaderboardRatingEntity.class)
    @Select("leaderboardId")
    @Select("mean")
    @Select("deviation")
    List<LeaderboardRating> loadPlayerRatings(@By(_LeaderboardRatingEntity.PLAYER_ID) int playerId);
}
