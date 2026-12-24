package com.faforever.server.game;

import com.faforever.server.game.PlayerGameState.Locked;
import com.faforever.server.game.PlayerGameState.Playing;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.message.client.dto.GameType;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GameMetricsTest {

    private static final FeaturedMod FAF_MOD = new FeaturedMod(1, "faf");
    private static final Leaderboard GLOBAL = new Leaderboard(1, "global");
    private static final Leaderboard LADDER = new Leaderboard(2, "ladder_1v1");
    private static final GameType.ServiceControlled MATCHMAKER = new GameType.ServiceControlled("matchmaker");

    private SimpleMeterRegistry meterRegistry;
    private GameMetrics gameMetrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        gameMetrics = new GameMetrics(meterRegistry);
    }

    private static GameHandler game(GameHandlerState state, Leaderboard leaderboard) {
        GameHandler gameHandler = mock(GameHandler.class);
        when(gameHandler.getState()).thenReturn(state);
        when(gameHandler.getDetails()).thenReturn(
                new GameDetails(new Visibility.Public(Set.of()), null, leaderboard, GameType.PlayerControlled.CUSTOM,
                                FAF_MOD, new GamePlayer(1, "host"), new RatingRange(false, null, null)));
        return gameHandler;
    }

    private double activeGames(GameHandlerState state, Leaderboard leaderboard) {
        return meterRegistry.get("faf.games.active")
                            .tags("featuredMod", FAF_MOD.technicalName(), "state", state.name(), "leaderboard",
                                  leaderboard.technicalName())
                            .gauge()
                            .value();
    }

    private double count(String name, String type, String result) {
        Counter counter = meterRegistry.find(name).tags("type", type, "result", result).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void testActiveGamesGroupedByStateAndLeaderboard() {
        gameMetrics.updateActiveGames(
                List.of(game(GameHandlerState.LOBBY, GLOBAL), game(GameHandlerState.LOBBY, GLOBAL),
                        game(GameHandlerState.LIVE, GLOBAL), game(GameHandlerState.LIVE, LADDER)));

        assertEquals(2, activeGames(GameHandlerState.LOBBY, GLOBAL));
        assertEquals(1, activeGames(GameHandlerState.LIVE, GLOBAL));
        assertEquals(1, activeGames(GameHandlerState.LIVE, LADDER));
    }

    @Test
    void testActiveGamesDropsRowsWithoutGames() {
        gameMetrics.updateActiveGames(List.of(game(GameHandlerState.LOBBY, GLOBAL)));

        gameMetrics.updateActiveGames(List.of());

        assertTrue(meterRegistry.find("faf.games.active").gauges().isEmpty());
    }

    @Test
    void testPlayerGameStatesGaugeCountsOnlyPlayingPlayers() {
        Map<Integer, PlayerGameState> states = Map.of(1, new Playing(10), 2, new Playing(11), 3,
                                                      new Locked(MATCHMAKER, Instant.EPOCH));

        gameMetrics.registerPlayerGameStates(states);

        assertEquals(2, meterRegistry.get("faf.player.game").gauge().value());
    }

    @Test
    void testGameActionCountedByTypeAndResult() {
        gameMetrics.recordGameAction("join", true);
        gameMetrics.recordGameAction("join", false);
        gameMetrics.recordGameAction("join", false);

        assertEquals(1, count("faf.games.action", "join", "success"));
        assertEquals(2, count("faf.games.action", "join", "failure"));
    }

    @Test
    void testSnapshotWriteCountedByTypeAndResult() {
        gameMetrics.recordSnapshotWrite("save", true);
        gameMetrics.recordSnapshotWrite("delete", false);

        assertEquals(1, count("faf.game.snapshot.write", "save", "success"));
        assertEquals(1, count("faf.game.snapshot.write", "delete", "failure"));
        assertEquals(0, count("faf.game.snapshot.write", "save", "failure"));
    }
}
