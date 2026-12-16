package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "flyway_schema_history")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class SchemaVersionEntity {

    @Id
    @Column(name = "installed_rank")
    private int installedRank;

    @Column(name = "version")
    private String version;

    @Column(name = "success")
    private boolean success;

}
