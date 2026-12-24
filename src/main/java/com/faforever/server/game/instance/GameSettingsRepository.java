package com.faforever.server.game.instance;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.MapVersionEntity;
import com.faforever.server.domain.ModVersionEntity;
import com.faforever.server.domain._MapVersionEntity;
import com.faforever.server.domain._ModVersionEntity;
import com.faforever.server.game.dto.setting.FAFMap;
import com.faforever.server.game.dto.setting.SimMod;
import io.quarkus.cache.CacheResult;
import jakarta.data.repository.By;
import jakarta.data.repository.Find;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Select;
import jakarta.transaction.Transactional;

import java.util.Optional;
import java.util.function.Function;

@Repository(dataStore = DataStores.FAF_LOBBY)
@Transactional
interface GameSettingsRepository {

    @Find(ModVersionEntity.class)
    @Select("uid")
    @Select("mod.name")
    @Select("ranked")
    @Transactional(Transactional.TxType.MANDATORY)
    Optional<SimMod.Vault> findVaultMod(@By(_ModVersionEntity.UID) String uid);

    @CacheResult(cacheName = "mod-version")
    default SimMod findMod(String uid) {
        return findVaultMod(uid).<SimMod>map(Function.identity()).orElseGet(() -> new SimMod.Unknown(uid));
    }

    @Find(MapVersionEntity.class)
    @Select("id")
    @Select("ranked")
    @Transactional(Transactional.TxType.MANDATORY)
    Optional<FAFMap.Vault> findVaultMap(@By(_MapVersionEntity.MAP_FOLDER_NAME) String mapName);

    @CacheResult(cacheName = "map-version")
    default FAFMap findMap(String mapFolderName) {
        if (mapFolderName.startsWith("neroxis_map_generator")) {
            return FAFMap.Neroxis.INSTANCE;
        }
        return findVaultMap(mapFolderName).<FAFMap>map(Function.identity()).orElse(FAFMap.Unknown.INSTANCE);
    }
}
