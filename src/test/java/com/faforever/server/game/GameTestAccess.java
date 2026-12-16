package com.faforever.server.game;

import com.faforever.server.game.event.GameUpdateEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/// Lets the integration tests, outside this package, see and reset the games and player game states, which stay in
/// memory for the whole run where the database cleanup can't reach them.
@ApplicationScoped
public class GameTestAccess {

    private final GameRegistry gameRegistry;
    private final PlayerGameStateRegistry playerGameStates;

    /// [GameRegistry] can't list its games, so the ones that published an update are remembered here. A game that never
    /// did still has its host playing it, unless the host's session ended.
    private final Set<Integer> knownGameIds = ConcurrentHashMap.newKeySet();

    GameTestAccess(GameRegistry gameRegistry, PlayerGameStateRegistry playerGameStates) {
        this.gameRegistry = gameRegistry;
        this.playerGameStates = playerGameStates;
    }

    void onGameUpdate(@Observes GameUpdateEvent event) {
        knownGameIds.add(event.gameId());
    }

    public boolean gameExists(int gameId) {
        return gameRegistry.contains(gameId);
    }

    public boolean isPlaying(int playerId, int gameId) {
        return playerGameStates.getStates().get(playerId) instanceof PlayerGameState.Playing(int playingGameId) &&
               playingGameId == gameId;
    }

    public boolean isLocked(int playerId) {
        return playerGameStates.getStates().get(playerId) instanceof PlayerGameState.Locked;
    }

    public boolean isFree(int playerId) {
        return !playerGameStates.getStates().containsKey(playerId);
    }

    /// Closes every game and frees every player.
    public void reset() {
        Set<Integer> gameIds = new HashSet<>(knownGameIds);
        playerGameStates.getStates().values().forEach(state -> {
            if (state instanceof PlayerGameState.Playing(int gameId)) {
                gameIds.add(gameId);
            }
        });
        gameIds.forEach(gameId -> {
            GameHandler gameHandler = gameRegistry.get(gameId);
            if (gameHandler != null) {
                gameHandler.closeGame();
            }
        });
        knownGameIds.clear();

        for (Map.Entry<Integer, PlayerGameState> entry : playerGameStates.getStates().entrySet()) {
            switch (entry.getValue()) {
                case PlayerGameState.Locked locked -> playerGameStates.releaseLock(entry.getKey(), locked.gameType());
                case PlayerGameState.Starting(PlayerGameState.StartId startId) ->
                        playerGameStates.cancelStart(entry.getKey(), startId);
                case PlayerGameState.Playing _ -> {}
            }
        }
    }
}
