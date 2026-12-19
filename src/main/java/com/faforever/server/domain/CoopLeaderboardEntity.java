package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalTime;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "coop_leaderboard")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class CoopLeaderboardEntity extends AbstractEntity {

    @Column(name = "mission")
    private int coopMapId;

    @Column(name = "gameuid")
    private int gameId;

    @Column(name = "player_count")
    private int numPlayers;

    @Column(name = "secondary")
    private boolean secondary;

    @Column(name = "time")
    private LocalTime completionTime;

    public CoopLeaderboardEntity(int coopMapId, int gameId, int numPlayers, boolean secondary,
                                 LocalTime completionTime) {
        this.coopMapId = coopMapId;
        this.gameId = gameId;
        this.numPlayers = numPlayers;
        this.secondary = secondary;
        this.completionTime = completionTime;
    }
}
