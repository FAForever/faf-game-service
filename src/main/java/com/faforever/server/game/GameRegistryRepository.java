package com.faforever.server.game;

import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.transaction.Transactional;

import java.util.Optional;

@Repository
@Transactional
interface GameRegistryRepository {

    @Query("select max(g.id) from GameEntity g")
    Optional<Integer> findMaxGameId();

}
