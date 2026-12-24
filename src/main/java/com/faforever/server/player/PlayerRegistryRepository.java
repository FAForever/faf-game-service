package com.faforever.server.player;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.LeaderboardEntity;
import com.faforever.server.domain.LeaderboardRatingEntity;
import com.faforever.server.domain._LeaderboardEntity;
import com.faforever.server.domain._LeaderboardRatingEntity;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.player.dto.LeaderboardRating;
import io.quarkus.cache.CacheResult;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface PlayerRegistryRepository {

    @Query("""
           select new Player(p.id, p.name)
           from PlayerEntity p
           where p.id = :playerId
           """)
    Optional<Player> loadPlayer(int playerId);

    @Find(LeaderboardRatingEntity.class)
    @Select("leaderboardId")
    @Select("mean")
    @Select("deviation")
    List<LeaderboardRating> loadPlayerRatings(@By(_LeaderboardRatingEntity.PLAYER_ID) int playerId);

    @Find(LeaderboardEntity.class)
    @Select("id")
    @Select("technicalName")
    @CacheResult(cacheName = "leaderboard-by-technical-name")
    @Nullable
    Leaderboard loadLeaderboard(@By(_LeaderboardEntity.TECHNICAL_NAME) String technicalName);
}
