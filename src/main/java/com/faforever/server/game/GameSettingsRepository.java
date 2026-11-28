package com.faforever.server.game;

import com.faforever.server.domain.GameEntity;
import com.faforever.server.domain.GamePlayerStatsEntity;
import com.faforever.server.domain.MapVersionEntity;
import com.faforever.server.domain._MapVersionEntity;
import com.faforever.server.game.dto.SimMod;
import io.quarkus.cache.CacheResult;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Insert;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Save;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.Optional;

@Repository
@Transactional
interface GameSettingsRepository {

    @Query("""
               select new Vault(mv.uid, mv.mod.name, mv.ranked) from ModVersionEntity mv where mv.uid = :uid
           """)
    Optional<SimMod.Vault> findSimMod(String uid);

    @CacheResult(cacheName = "mod-version")
    default SimMod findSimModOrUnknown(String uid) {
        SimMod.Vault vaultMod = findSimMod(uid).orElse(null);
        if (vaultMod != null) {
            return vaultMod;
        }
        return new SimMod.Unknown(uid);
    }

    @Find
    @CacheResult(cacheName = "map-version")
    Optional<MapVersionEntity> findMap(@By(_MapVersionEntity.MAP_FOLDER_NAME) String mapName);

    @Save
    GameEntity save(GameEntity game);

    @Insert
    void insertPlayerStats(Collection<GamePlayerStatsEntity> gamePlayerStats);
}
