package com.faforever.server.flyway;

import com.faforever.server.domain.DataStores;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;

import java.util.Optional;

@Repository(dataStore = DataStores.FAF_LOBBY)
interface SchemaVersionRepository {

    @Query("select s.version from SchemaVersionEntity s where s.version is not null and s.success order by s.installedRank desc limit 1")
    Optional<String> findMaxVersion();
}
