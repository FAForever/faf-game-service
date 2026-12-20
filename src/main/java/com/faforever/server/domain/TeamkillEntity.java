package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "teamkills")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TeamkillEntity extends AbstractEntity {

    @Column(name = "teamkiller")
    private int teamkillerId;

    @Column(name = "victim")
    private int victimId;

    @Column(name = "game_id")
    private int gameId;

    @Column(name = "gametime")
    private int gameTime;

    public TeamkillEntity(int teamkillerId, int victimId, int gameId, int gameTime) {
        this.teamkillerId = teamkillerId;
        this.victimId = victimId;
        this.gameId = gameId;
        this.gameTime = gameTime;
    }
}
