package com.faforever.server.game;

import com.faforever.server.domain.FeaturedModEntity;
import com.faforever.server.domain.FriendOrFoeEntity;
import com.faforever.server.domain.LeaderboardEntity;
import com.faforever.server.domain.PlayerEntity;
import com.faforever.server.domain._FeaturedModEntity;
import com.faforever.server.domain._FriendOrFoeEntity;
import com.faforever.server.domain._LeaderboardEntity;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import io.quarkus.cache.CacheResult;
import jakarta.annotation.Nullable;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;

import java.util.List;

@Repository
@Transactional
interface GameMessageHandlerRepository {

    @Find(FriendOrFoeEntity.class)
    @Select("id.subjectId")
    List<Integer> loadFriendsAndFoes(@By(_FriendOrFoeEntity.ID_PLAYER_ID) int playerId,
                                     @By(_FriendOrFoeEntity.STATUS) FriendOrFoeEntity.Status status);


    @Find(PlayerEntity.class)
    @Select("id")
    @Select("name")
    @Nullable
    @CacheResult(cacheName = "player")
    GamePlayer loadPlayer(@By(By.ID) int id);

    @Find(FeaturedModEntity.class)
    @Select("id")
    @Select("technicalName")
    @CacheResult(cacheName = "featured-mod")
    @Nullable
    FeaturedMod loadFeaturedMod(@By(_FeaturedModEntity.TECHNICAL_NAME) String technicalName);

    @Find(LeaderboardEntity.class)
    @Select("id")
    @Select("technicalName")
    @CacheResult(cacheName = "leaderboard")
    @Nullable
    Leaderboard loadLeaderboard(@By(_LeaderboardEntity.TECHNICAL_NAME) String technicalName);
}
