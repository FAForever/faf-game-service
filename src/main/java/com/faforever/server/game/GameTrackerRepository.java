package com.faforever.server.game;

import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.transaction.Transactional;

@Repository
@Transactional
interface GameTrackerRepository {

    @Query("select max(g.id) from GameEntity g")
    int findMaxGameId();

}
