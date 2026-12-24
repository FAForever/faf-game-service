package com.faforever.server.game.instance;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.message.service.ServiceGameRequest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;

@ApplicationScoped
public class GameHandlerFactory {

    /// The setup of the game [#create] is creating, bound only while it creates the game's handler.
    private static final ScopedValue<GameSetup> GAME_SETUP = ScopedValue.newInstance();

    private final Instance<GameHandler> gameHandlerInstance;

    GameHandlerFactory(Instance<GameHandler> gameHandlerInstance) {
        this.gameHandlerInstance = gameHandlerInstance;
    }

    /// Produces the setup of the game being created, which the [GameHandler] and the beans created with it are
    /// injected with. Fails if injected anywhere outside [#create].
    @Produces
    @Dependent
    static GameSetup gameSetup() {
        return GAME_SETUP.orElseThrow(
                () -> new IllegalStateException("GameSetup can only be injected while a game is being created"));
    }

    public GameHandler create(int gameId, String title, String mapName, GameDetails details) {
        GameSetup gameSetup = new GameSetup(gameId, title, mapName, details);
        return ScopedValue.where(GAME_SETUP, gameSetup).call(gameHandlerInstance::get);
    }

    public GameHandler createServiceGame(int gameId, ServiceGameRequest request, GameDetails details) {
        GameHandler gameHandler = create(gameId, request.gameTitle(), request.mapName(), details);
        gameHandler.initializeServiceRequestSettings(request.gameOptions(), request.playerLaunchParameters());
        return gameHandler;
    }

    /// Recreates the game recorded in `snapshot`, in the state it was recorded in. Restoring can close the game straight
    /// away, so the returned handler may already be [GameHandlerState#ENDED].
    public GameHandler restore(GameSnapshot snapshot) {
        GameSnapshot.Settings settings = snapshot.settings();
        GameHandler gameHandler = create(snapshot.gameId(), settings.title(), settings.mapFolderName(),
                                         snapshot.details().toGameDetails());
        gameHandler.restore(snapshot);
        return gameHandler;
    }

    public void destroy(GameHandler gameHandler) {
        gameHandlerInstance.destroy(gameHandler);
    }
}
