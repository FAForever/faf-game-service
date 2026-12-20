package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "game_join_log")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GameJoinLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long id;

    @Column(name = "player_id")
    private int playerId;

    @Column(name = "game_id")
    private int gameId;

    public GameJoinLogEntity(int playerId, int gameId) {
        this.playerId = playerId;
        this.gameId = gameId;
    }
}
