package com.faforever.server.domain;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.time.Instant;

@Getter
@PersistenceUnit(DataStores.FAF_LOBBY)
@Entity
@Table(name = "game_player_stats")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SuppressWarnings("NullAway.Init")
public class GamePlayerStatsEntity extends AbstractEntity {

    @ManyToOne
    @JoinColumn(name = "gameId")
    private GameEntity game;

    @Column(name = "playerId")
    private int playerId;

    @Column(name = "AI")
    private boolean ai;

    @Column(name = "faction")
    private int factionIndex;

    @Column(name = "color")
    private int colorIndex;

    @Column(name = "team")
    private int teamIndex;

    @Column(name = "place")
    private int slotIndex;

    @Column(name = "mean")
    private double mean;

    @Column(name = "deviation")
    private double deviation;

    @Column(name = "after_mean")
    private double afterMean;

    @Column(name = "after_deviation")
    private double afterDeviation;

    @Column(name = "score")
    private int score;

    @Column(name = "scoreTime")
    private @Nullable Instant scoreTime;

    @Column(name = "result")
    @Enumerated(EnumType.STRING)
    private @Nullable GameOutcome outcome;

    public GamePlayerStatsEntity(GameEntity game, int playerId, boolean ai, int factionIndex, int colorIndex,
                                 int teamIndex,
                                 int slotIndex, double mean, double deviation, int score) {
        this.game = game;
        this.playerId = playerId;
        this.ai = ai;
        this.factionIndex = factionIndex;
        this.colorIndex = colorIndex;
        this.teamIndex = teamIndex;
        this.slotIndex = slotIndex;
        this.mean = mean;
        this.deviation = deviation;
        this.score = score;
    }
}
