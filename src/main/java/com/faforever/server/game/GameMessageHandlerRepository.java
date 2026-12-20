package com.faforever.server.game;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.FeaturedModEntity;
import com.faforever.server.domain.FriendOrFoeEntity;
import com.faforever.server.domain.GameJoinLogEntity;
import com.faforever.server.domain.LeaderboardRatingEntity;
import com.faforever.server.domain._FeaturedModEntity;
import com.faforever.server.domain._FriendOrFoeEntity;
import com.faforever.server.domain._LeaderboardRatingEntity;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.player.dto.LeaderboardRating;
import io.quarkus.cache.CacheResult;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface GameMessageHandlerRepository {

    @Find(LeaderboardRatingEntity.class)
    @Select("leaderboardId")
    @Select("mean")
    @Select("deviation")
    Optional<LeaderboardRating> loadPlayerRating(@By(_LeaderboardRatingEntity.PLAYER_ID) int playerId,
                                                 @By(_LeaderboardRatingEntity.LEADERBOARD_ID) int leaderboardId);

    @Find(FeaturedModEntity.class)
    @Select("id")
    @Select("technicalName")
    @CacheResult(cacheName = "featured-mod")
    @Nullable
    FeaturedMod loadFeaturedMod(@By(_FeaturedModEntity.TECHNICAL_NAME) String technicalName);

    @Find(FriendOrFoeEntity.class)
    @Select("id.subjectId")
    List<Integer> loadFriendsAndFoes(@By(_FriendOrFoeEntity.ID_PLAYER_ID) int playerId,
                                     @By(_FriendOrFoeEntity.STATUS) FriendOrFoeEntity.Status status);

    @Insert
    void insertJoinLog(GameJoinLogEntity joinLog);

}
