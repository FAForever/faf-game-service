package com.faforever.server.game;

import com.faforever.server.domain.GameEntity;
import com.faforever.server.domain.GamePlayerStatsEntity;
import com.faforever.server.domain.MapVersionEntity;
import com.faforever.server.domain.ModVersionEntity;
import com.faforever.server.domain._MapVersionEntity;
import com.faforever.server.domain._ModVersionEntity;
import io.quarkus.cache.CacheResult;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Save;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
@Transactional
interface GameSettingsRepository {

    @Find
    @CacheResult(cacheName = "mod-version")
    Optional<ModVersionEntity> findMod(@By(_ModVersionEntity.UID) String uid);

    @Find
    @CacheResult(cacheName = "map-version")
    Optional<MapVersionEntity> findMap(@By(_MapVersionEntity.MAP_FOLDER_NAME) String mapName);

    @Save
    GameEntity save(GameEntity game);

    @Insert
    void insertPlayerStats(List<GamePlayerStatsEntity> gamePlayerStats);
}
