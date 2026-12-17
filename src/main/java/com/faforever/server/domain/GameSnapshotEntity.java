package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/// The latest snapshot of an open game, in the service's own database rather than the FAF database.
@Getter
@PersistenceUnit(DataStores.GAME_SNAPSHOTS)
@Entity
@Table(name = "game_snapshot")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class GameSnapshotEntity {

    @Id
    @Column(name = "game_id")
    private int gameId;

    @Column(name = "format_version")
    private int formatVersion;

    /// The snapshot as JSON text. PostgreSQL doesn't convert text to `jsonb` on its own, hence the cast.
    @Column(name = "snapshot")
    @JdbcTypeCode(SqlTypes.JSON)
    private String snapshot;

    @Column(name = "recorded_at")
    private Instant recordedAt;

    public GameSnapshotEntity(int gameId, int formatVersion, String snapshot, Instant recordedAt) {
        this.gameId = gameId;
        this.formatVersion = formatVersion;
        this.snapshot = snapshot;
        this.recordedAt = recordedAt;
    }
}
