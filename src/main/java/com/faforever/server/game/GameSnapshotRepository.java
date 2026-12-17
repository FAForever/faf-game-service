package com.faforever.server.game;

import com.faforever.server.domain.DataStores;
import com.faforever.server.domain.GameSnapshotEntity;
import jakarta.data.repository.Find;
import jakarta.data.repository.Query;
import jakarta.data.repository.Repository;
import jakarta.data.repository.Save;
import jakarta.transaction.Transactional;

import java.util.List;

@Repository(dataStore = DataStores.GAME_SNAPSHOTS)
@Transactional
interface GameSnapshotRepository {

    @Find
    List<GameSnapshotEntity> findAll();

    /// Inserts the snapshot, or replaces the one recorded for its game.
    @Save
    void save(GameSnapshotEntity snapshot);

    @Query("delete from GameSnapshotEntity e where e.gameId = :gameId")
    void deleteByGameId(int gameId);
}
