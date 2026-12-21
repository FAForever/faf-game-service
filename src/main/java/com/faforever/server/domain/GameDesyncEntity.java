package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "game_desync")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class GameDesyncEntity {

    @EmbeddedId
    private Id id;

    @Column(name = "reported_at")
    private Instant reportedAt;

    @Column(name = "game_time")
    private int gameTime;

    public GameDesyncEntity(int gameId, int playerId, Instant reportedAt, int gameTime) {
        this.id = new Id(gameId, playerId);
        this.reportedAt = reportedAt;
        this.gameTime = gameTime;
    }

    @Embeddable
    public record Id(
            @Column(name = "game_id")
            int gameId,
            @Column(name = "player_id")
            int playerId
    ) {}
}
