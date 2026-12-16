package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.time.Instant;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "game_stats")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class GameEntity {

    @Id
    private @Nullable Integer id;

    @Column(name = "gameName")
    private String title;

    @Column(name = "startTime")
    private Instant startDateTime;

    @Column(name = "endTime")
    private @Nullable Instant endDateTime;

    @Column(name = "gameMod")
    private int featuredModId;

    @Column(name = "host")
    private int hostId;

    @Column(name = "mapId")
    private @Nullable Integer mapVersionId;

    @Column(name = "validity")
    private GameValidity validity;

    @Column(name = "gameType")
    @Enumerated(EnumType.STRING)
    private GameVictory victory;

    public GameEntity(int id, String title, Instant startDateTime, int featuredModId, int hostId,
                      @Nullable Integer mapVersionId, GameValidity validity, GameVictory victory) {
        this.id = id;
        this.title = title;
        this.startDateTime = startDateTime;
        this.featuredModId = featuredModId;
        this.hostId = hostId;
        this.mapVersionId = mapVersionId;
        this.validity = validity;
        this.victory = victory;
    }
}
