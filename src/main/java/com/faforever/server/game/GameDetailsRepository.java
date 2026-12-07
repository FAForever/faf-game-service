package com.faforever.server.game;


import com.faforever.server.domain.FeaturedModEntity;
import com.faforever.server.domain.LeaderboardEntity;
import com.faforever.server.domain.PlayerEntity;
import com.faforever.server.domain._FeaturedModEntity;
import com.faforever.server.domain._LeaderboardEntity;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import io.quarkus.cache.CacheInvalidate;
import io.quarkus.cache.CacheResult;
import jakarta.annotation.Nullable;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.List;

@Transactional
@Repository
interface GameDetailsRepository {

    @Find(FeaturedModEntity.class)
    @Select("id")
    @Select("technicalName")
    @CacheResult(cacheName = "featured-mod")
    @Nullable
    FeaturedMod loadFeaturedMod(@By(_FeaturedModEntity.ID) int id);


    @Find(LeaderboardEntity.class)
    @Select("id")
    @Select("technicalName")
    @CacheResult(cacheName = "leaderboard")
    @Nullable
    Leaderboard loadLeaderboard(@By(_LeaderboardEntity.ID) int id);

    @Find(PlayerEntity.class)
    @Select("id")
    @Select("name")
    @Nullable
    @CacheResult(cacheName = "player")
    GamePlayer loadPlayer(@By(By.ID) int id);

    @Find(PlayerEntity.class)
    @Select("id")
    @Select("name")
    List<GamePlayer> loadPlayers(@By(By.ID) Collection<Integer> ids);

    @Transactional(Transactional.TxType.SUPPORTS)
    @CacheInvalidate(cacheName = "player")
    default void evictPlayerFromCache(int id) {}

}
