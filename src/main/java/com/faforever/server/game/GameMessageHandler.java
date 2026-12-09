package com.faforever.server.game;

import com.faforever.server.domain.FriendOrFoeEntity;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.RatingRange;
import com.faforever.server.game.dto.Visibility;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.service.InboundGameMessage;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;

import java.nio.charset.StandardCharsets;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class GameMessageHandler {

    private final GameTracker gameTracker;

    private final GameMessageHandlerRepository gameMessageHandlerRepository;
    private final GameDetailsRepository gameDetailsRepository;

    @Incoming("game-inbound")
    public void handleRequest(InboundGameMessage<GameMessage.Client> request) {
        long sessionId = request.sessionId();
        int playerId = request.playerId();
        switch (request.message()) {
            case GameMessage.HostGameRequest hostGameRequest -> hostGame(sessionId, playerId, hostGameRequest);
            case GameMessage.JoinGameRequest joinGameRequest -> joinGame(sessionId, playerId, joinGameRequest);
            case GameMessage.RestoreGameSessionRequest restoreGameSessionRequest ->
                    restoreGameSession(sessionId, playerId, restoreGameSessionRequest);
        }
    }

    private void hostGame(long sessionId, int playerId, GameMessage.HostGameRequest hostMessage) {
        String title = hostMessage.title();
        if (title.isBlank()) {
            throw new IllegalStateException("Title must not be empty");
        }

        if (!StandardCharsets.US_ASCII.newEncoder().canEncode(title)) {
            throw new IllegalStateException("Title must contain only ascii characters");
        }

        String featuredModTechnicalName = hostMessage.featuredMod();
        if (featuredModTechnicalName == null) {
            featuredModTechnicalName = "faf";
        }
        FeaturedMod featuredMod = gameMessageHandlerRepository.loadFeaturedMod(featuredModTechnicalName);
        if (featuredMod == null) {
            throw new IllegalStateException("Unknown featured mod %s".formatted(featuredModTechnicalName));
        }

        String mapName = hostMessage.mapName();
        if (mapName == null) {
            mapName = "scmp_007";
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


        Leaderboard leaderboard = gameDetailsRepository.loadLeaderboard(1);
        if (leaderboard == null) {
            throw new IllegalStateException("Unknown leaderboard id 1");
        }

        GamePlayer host = gameDetailsRepository.loadPlayer(playerId);
        if (host == null) {
            throw new IllegalStateException("Unknown player id");
        }

        gameTracker.hostGame(sessionId, title, mapName,
                             new GameDetails(visibility, hostMessage.password(), leaderboard,
                                             GameType.PlayerControlled.CUSTOM,
                                             featuredMod, host,
                                             new RatingRange(enforceRatingRange, ratingMin, ratingMax)),
                             hostMessage.requestId());
    }

    private void joinGame(long sessionId, int playerId, GameMessage.JoinGameRequest joinMessage) {
        GamePlayer player = gameDetailsRepository.loadPlayer(playerId);
        if (player == null) {
            throw new IllegalStateException("Unknown player id");
        }

        gameTracker.joinGame(sessionId, player, joinMessage.gameId(), joinMessage.password(), joinMessage.requestId());
    }

    private void restoreGameSession(long sessionId, int playerId,
                                    GameMessage.RestoreGameSessionRequest restoreMessage) {
        gameTracker.restoreConnectionToGame(sessionId, playerId, restoreMessage.gameId());
    }
}
