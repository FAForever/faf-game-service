package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "mod_stats")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ModStatsEntity {

    @Id
    @Column(name = "mod_id")
    private int modId;

    @Column(name = "times_played")
    private int timesPlayed;
}
