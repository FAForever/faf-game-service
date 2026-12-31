package com.faforever.server.game;

import com.faforever.server.domain.FriendOrFoeEntity;
import com.faforever.server.domain.GameJoinLogEntity;
import com.faforever.server.game.PlayerGameState.StartId;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.event.GamePlayerEvent;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.interceptor.cdi.MDCPopulated;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.service.InboundGameMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.eclipse.microprofile.reactive.messaging.Incoming;

import java.nio.charset.StandardCharsets;

@Slf4j
@ApplicationScoped
public class GameMessageHandler {

    private final Emitter<OutboundGameMessage<GameMessage.Server>> outboundEmitter;
    private final PlayerGameStateRegistry playerGameStatesRegistry;
    private final GameRegistry gameRegistry;
    private final GameMessageHandlerRepository gameMessageHandlerRepository;
    private final GameObjectRepository gameObjectRepository;
    private final GameMetrics gameMetrics;

    GameMessageHandler(@Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> outboundEmitter,
                       PlayerGameStateRegistry playerGameStatesRegistry, GameRegistry gameRegistry,
                       GameMessageHandlerRepository gameMessageHandlerRepository,
                       GameObjectRepository gameObjectRepository, GameMetrics gameMetrics) {
        this.outboundEmitter = outboundEmitter;
        this.playerGameStatesRegistry = playerGameStatesRegistry;
        this.gameRegistry = gameRegistry;
        this.gameMessageHandlerRepository = gameMessageHandlerRepository;
        this.gameObjectRepository = gameObjectRepository;
        this.gameMetrics = gameMetrics;
    }

    @Incoming("game-inbound")
    @MDCPopulated
    void handleRequest(InboundGameMessage<GameMessage.Client> request) {
        boolean success = false;
        try {
            success = processRequest(request);
        } catch (RuntimeException e) {
            LOG.warn("Unable to process request {}", request.message(), e);
            throw e;
        } finally {
            gameMetrics.recordGameAction(actionType(request.message()), success);
        }
    }

    boolean processRequest(InboundGameMessage<GameMessage.Client> request) {
        long sessionId = request.sessionId();
        int playerId = request.playerId();
        return switch (request.message()) {
            case GameMessage.HostGameRequest hostGameRequest -> hostGame(sessionId, playerId, hostGameRequest);
            case GameMessage.JoinGameRequest joinGameRequest -> joinGame(sessionId, playerId, joinGameRequest);
            case GameMessage.RestoreGameSessionRequest restoreGameSessionRequest ->
                    restoreConnectionToGame(sessionId, playerId, restoreGameSessionRequest);
        };
    }

    private static String actionType(GameMessage.Client message) {
        return switch (message) {
            case GameMessage.HostGameRequest _ -> "host";
            case GameMessage.JoinGameRequest _ -> "join";
            case GameMessage.RestoreGameSessionRequest _ -> "restore";
        };
    }

    private boolean hostGame(long sessionId, int playerId, GameMessage.HostGameRequest hostMessage) {
        String requestId = hostMessage.requestId();
        String title = hostMessage.title();
        if (title.isBlank()) {
            return hostFailed(sessionId, requestId, "title_empty");
        }

        if (!StandardCharsets.US_ASCII.newEncoder().canEncode(title)) {
            return hostFailed(sessionId, requestId, "title_not_ascii");
        }

        String featuredModTechnicalName = hostMessage.featuredMod();
        if (featuredModTechnicalName == null) {
            featuredModTechnicalName = "faf";
        }
        FeaturedMod featuredMod = gameMessageHandlerRepository.loadFeaturedMod(featuredModTechnicalName);
        if (featuredMod == null) {
            LOG.warn("Unknown featured mod {}", featuredModTechnicalName);
            return hostFailed(sessionId, requestId, "unknown_featured_mod");
        }

        String mapName = hostMessage.mapName();
        if (mapName == null) {
            mapName = "scmp_007";
        } else if (!MapNameValidator.isValid(mapName)) {
            LOG.warn("Invalid map name {}", mapName);
            return hostFailed(sessionId, requestId, "invalid_map_name");
        }

        Integer ratingMax = hostMessage.ratingMax();
        Integer ratingMin = hostMessage.ratingMin();
        boolean enforceRatingRange = hostMessage.enforceRatingRange();

        Visibility visibility = switch (hostMessage.visibility()) {
            case PUBLIC -> new Visibility.Public(
                    gameMessageHandlerRepository.loadFriendsAndFoes(playerId, FriendOrFoeEntity.Status.FOE));
            case PRIVATE -> new Visibility.Private(
                    gameMessageHandlerRepository.loadFriendsAndFoes(playerId, FriendOrFoeEntity.Status.FRIEND));
        };


        Leaderboard leaderboard = gameObjectRepository.loadLeaderboard(1);
        if (leaderboard == null) {
            LOG.error("Unknown leaderboard id 1");
            return hostFailed(sessionId, requestId, "unknown_leaderboard");
        }

        GamePlayer host = gameObjectRepository.loadPlayer(playerId);
        if (host == null) {
            LOG.warn("Unknown host player id {}", playerId);
            return hostFailed(sessionId, requestId, "unknown_player");
        }

        GameType.PlayerControlled gameType = featuredModTechnicalName.equalsIgnoreCase("coop") ?
                                             GameType.PlayerControlled.COOP :
                                             GameType.PlayerControlled.CUSTOM;
        GameDetails gameDetails = new GameDetails(visibility, hostMessage.password(), leaderboard,
                                                  gameType, featuredMod, host,
                                                  new RatingRange(enforceRatingRange, ratingMin, ratingMax));
        StartId startId = new StartId.Host(requestId);
        if (!playerGameStatesRegistry.tryPrepareStart(host.id(), gameDetails.gameType(), startId)) {
            return hostFailed(sessionId, requestId, "player_not_ready");
        }

        GameHandler gameHandler = gameRegistry.create(title, mapName, gameDetails);
        if (!playerGameStatesRegistry.start(gameHandler, new PlayerLaunchDetails.Manual(sessionId, host), startId)) {
            gameHandler.closeGame();
            return hostFailed(sessionId, requestId, "player_not_ready");
        }

        LOG.info("Player {} hosted game {}", playerId, gameHandler.getGameId());
        return true;
    }

    private boolean hostFailed(long sessionId, String requestId, String reason) {
        LOG.info("Rejected hosting a game: {}", reason);
        outboundEmitter.send(
                OutboundGameMessage.forSession(sessionId, new GameMessage.GameHostFailed(requestId, reason)));
        return false;
    }

    private boolean joinGame(long sessionId, int playerId, GameMessage.JoinGameRequest joinMessage) {
        String requestId = joinMessage.requestId();
        int gameId = joinMessage.gameId();
        logJoinAttempt(playerId, gameId);

        GamePlayer player = gameObjectRepository.loadPlayer(playerId);
        if (player == null) {
            LOG.warn("Unknown joining player id {}", playerId);
            return joinFailed(sessionId, requestId, "unknown_player", gameId);
        }

        GameHandler gameHandler = gameRegistry.get(gameId);
        if (gameHandler == null) {
            return joinFailed(sessionId, requestId, "host_left_game", gameId);
        }

        GameHandler.JoinCheck joinCheck = gameHandler.checkJoin(
                playerId, joinMessage.password(),
                leaderboard -> gameMessageHandlerRepository.loadPlayerRating(playerId, leaderboard.id()).orElse(null));
        String rejection = switch (joinCheck) {
            case JOINABLE -> null;
            case NOT_JOINABLE -> "game_not_ready";
            case WRONG_PASSWORD -> "bad_password";
            case NOT_ELIGIBLE -> "not_eligible";
        };
        if (rejection != null) {
            return joinFailed(sessionId, requestId, rejection, gameId);
        }

        if (!playerGameStatesRegistry.start(gameHandler, new PlayerLaunchDetails.Manual(sessionId, player), null)) {
            return joinFailed(sessionId, requestId, "player_not_ready", gameId);
        }

        LOG.info("Player {} joined game {}", playerId, gameId);
        return true;
    }

    private void logJoinAttempt(int playerId, int gameId) {
        try {
            gameMessageHandlerRepository.insertJoinLog(new GameJoinLogEntity(playerId, gameId));
        } catch (RuntimeException e) {
            LOG.warn("Unable to log join of game {}", gameId, e);
        }
    }

    private boolean joinFailed(long sessionId, String requestId, String reason, int gameId) {
        LOG.info("Rejected joining game {}: {}", gameId, reason);
        outboundEmitter.send(
                OutboundGameMessage.forSession(sessionId, new GameMessage.GameJoinFailed(requestId, reason, gameId)));
        return false;
    }

    private boolean restoreConnectionToGame(long sessionId, int playerId,
                                            GameMessage.RestoreGameSessionRequest restoreMessage) {
        String requestId = restoreMessage.requestId();
        int gameId = restoreMessage.gameId();
        GameHandler gameHandler = gameRegistry.get(gameId);
        if (gameHandler == null) {
            return restoreFailed(sessionId, requestId, "game_not_found", gameId);
        }

        if (!playerGameStatesRegistry.tryRestore(playerId, gameId)) {
            return restoreFailed(sessionId, requestId, "player_not_ready", gameId);
        }

        return switch (gameHandler.updatePlayerSession(playerId, sessionId)) {
            case RESTORED -> true;
            case NOT_IN_GAME -> {
                playerGameStatesRegistry.onPlayerLeftGame(new GamePlayerEvent.Left(gameId, playerId));
                yield restoreFailed(sessionId, requestId, "not_in_game", gameId);
            }
            case ENDED -> restoreFailed(sessionId, requestId, "player_ended", gameId);
        };
    }

    private boolean restoreFailed(long sessionId, String requestId, String reason, int gameId) {
        LOG.info("Rejected restoring the connection to game {}: {}", gameId, reason);
        outboundEmitter.send(OutboundGameMessage.forSession(sessionId,
                                                            new GameMessage.GameRestoreFailed(requestId, reason,
                                                                                              gameId)));
        return false;
    }
}
