package com.faforever.server.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.time.OffsetDateTime;

@Getter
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
    private OffsetDateTime startDateTime;

    @Column(name = "endTime")
    private @Nullable OffsetDateTime endDateTime;

    @Column(name = "gameMod")
    private int featuredModId;

    @Column(name = "host")
    private int hostId;

    @ManyToOne
    @JoinColumn(name = "mapId")
    private @Nullable MapVersionEntity mapVersion;

    @Column(name = "validity")
    private GameValidity validity;

    @Column(name = "gameType")
    @Enumerated(EnumType.STRING)
    private GameVictory victory;

    public GameEntity(int id, String title, OffsetDateTime startDateTime, int featuredModId, int hostId,
                      @Nullable MapVersionEntity mapVersion, GameValidity validity, GameVictory victory) {
        this.id = id;
        this.title = title;
        this.startDateTime = startDateTime;
        this.featuredModId = featuredModId;
        this.hostId = hostId;
        this.mapVersion = mapVersion;
        this.validity = validity;
        this.victory = victory;
    }
}
