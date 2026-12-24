package com.faforever.server.game.instance;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.LeaderboardRatingEntity;
import com.faforever.server.domain._LeaderboardRatingEntity;
import com.faforever.server.player.dto.LeaderboardRating;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;

import java.util.Optional;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface GameHandlerRepository {

    @Find(LeaderboardRatingEntity.class)
    @Select("leaderboardId")
    @Select("mean")
    @Select("deviation")
    Optional<LeaderboardRating> loadPlayerRating(@By(_LeaderboardRatingEntity.PLAYER_ID) int playerId, @By(_LeaderboardRatingEntity.LEADERBOARD_ID) int leaderboardId);

}
