package com.faforever.server.game;

import com.faforever.server.game.PlayerGameState.StartId;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.service.PlayerLockRequest;
import com.faforever.server.message.service.PlayerLockResponse;
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.message.service.ServiceGameResponse;
import io.micrometer.core.annotation.Counted;
import io.micrometer.core.annotation.Timed;
import io.smallrye.common.annotation.RunOnVirtualThread;
import io.smallrye.reactive.messaging.rabbitmq.IncomingRabbitMQMetadata;
import io.smallrye.reactive.messaging.rabbitmq.OutgoingRabbitMQMetadata;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Outgoing;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Handles player lock and game launch requests from other services.
 */
@Slf4j
@ApplicationScoped
@RunOnVirtualThread
@RequiredArgsConstructor
class ServiceGameRequestHandler {

    private final GameRegistry gameRegistry;
    private final PlayerGameStateRegistry playerGameStates;
    private final GameObjectRepository gameObjectRepository;

    @Incoming("player-lock-request")
    @Outgoing("player-lock-response")
    @Timed(value = "faf.player.lock.handle", histogram = true)
    Message<PlayerLockResponse> handlePlayerLockRequest(Message<PlayerLockRequest> message) {
        PlayerLockRequest request = message.getPayload();

        int playerId = request.playerId();
        GameType.ServiceControlled gameType = request.gameType();
        boolean accepted = switch (request.action()) {
            case PlayerLockRequest.Action.Acquire(Duration expiry) ->
                    playerGameStates.tryLock(playerId, gameType, expiry);
            case PlayerLockRequest.Action.Release() -> {
                playerGameStates.releaseLock(playerId, gameType);
                yield true;
            }
        };

        PlayerLockResponse.State state = accepted ?
                                         new PlayerLockResponse.State.Accepted() :
                                         new PlayerLockResponse.State.Rejected();
        String fallbackRoutingKey = accepted ? "player.lock.accepted" : "player.lock.rejected";
        return message.withPayload(new PlayerLockResponse(request.requestId(), state))
                      .addMetadata(createOutgoingMetadata(message, fallbackRoutingKey));
    }

    /**
     * Launches a game requested by a service. Players' locks are always consumed: on any rejection or failure the
     * players' lock or launching state is cleared rather than restored to the lock they held. See
     * {@link ServiceGameRequest} for the contract with the requesting service.
     */
    @Incoming("game-launch-request")
    @Outgoing("game-launch-response")
    @Timed(value = "faf.game.launch", histogram = true)
    @Counted(value = "faf.games.action", extraTags = {"type", "service-launch"})
    Message<ServiceGameResponse> handleServiceLaunchRequest(Message<ServiceGameRequest> message) {
        ServiceGameRequest request = message.getPayload();
        GameType.ServiceControlled gameType = request.gameType();
        StartId startId = new StartId.Service(request.requestId());
        Set<Integer> playerIds = request.playerLaunchParameters()
                                        .stream()
                                        .map(ServiceGameRequest.LaunchParameters::playerId)
                                        .collect(Collectors.toSet());

        ServiceGame serviceGame = prepareServiceGame(request, playerIds);
        if (serviceGame == null ||
            !playerIds.stream().allMatch(playerId -> playerGameStates.tryPrepareStart(playerId, gameType, startId))) {
            playerIds.forEach(playerId -> {
                playerGameStates.releaseLock(playerId, gameType);
                playerGameStates.cancelStart(playerId, startId);
            });
            return message.withPayload(new ServiceGameResponse(request.requestId(),
                                                               new ServiceGameResponse.State.Rejected()))
                          .addMetadata(createOutgoingMetadata(message, "game.launch.rejected"));
        }

        GameHandler gameHandler = gameRegistry.create(request.gameTitle(), request.mapName(),
                                                      serviceGame.gameDetails());
        Runnable abortLaunch = () -> {
            gameHandler.closeGame();
            playerIds.forEach(playerId -> playerGameStates.cancelStart(playerId, startId));
        };

        return message.withPayload(new ServiceGameResponse(request.requestId(),
                                                           new ServiceGameResponse.State.Accepted(
                                                                   gameHandler.getGameId())))
                      .withAck(() -> {
                          if (!serviceGame.launchDetails()
                                          .stream()
                                          .allMatch(
                                                  details -> playerGameStates.start(gameHandler, details, startId))) {
                              abortLaunch.run();
                          }
                          return message.ack();
                      })
                      .withNack(throwable -> {
                          abortLaunch.run();
                          return message.nack(throwable);
                      })
                      .addMetadata(createOutgoingMetadata(message, "game.launch.accepted"));
    }

    /**
     * Loads everything needed to create the requested game, without touching any player's state.
     *
     * @return the game to create, or null if the request is invalid
     */
    private @Nullable ServiceGame prepareServiceGame(ServiceGameRequest request, Set<Integer> playerIds) {
        Collection<ServiceGameRequest.LaunchParameters> launchParameters = request.playerLaunchParameters();
        if (playerIds.size() != launchParameters.size()) {
            LOG.warn("Duplicate players found in launch parameters: {}", launchParameters);
            return null;
        }

        if (!playerIds.contains(request.hostId())) {
            LOG.warn("Host {} is not one of the launched players {}", request.hostId(), playerIds);
            return null;
        }

        Leaderboard leaderboard = gameObjectRepository.loadLeaderboard(request.leaderboardId());
        if (leaderboard == null) {
            LOG.warn("Unable to find leaderboard {}", request.leaderboardId());
            return null;
        }

        FeaturedMod featuredMod = gameObjectRepository.loadFeaturedMod(request.featuredModId());
        if (featuredMod == null) {
            LOG.warn("Unable to find featured mod {}", request.featuredModId());
            return null;
        }

        Map<Integer, GamePlayer> playerMap = playerIds.stream()
                                                      .map(gameObjectRepository::loadPlayer)
                                                      .filter(Objects::nonNull)
                                                      .collect(Collectors.toMap(GamePlayer::id,
                                                                                Function.identity()));
        if (!playerMap.keySet().equals(playerIds)) {
            LOG.warn("Loaded players do not match requested players: Found {}, Wanted {}", playerMap.keySet(),
                     playerIds);
            return null;
        }

        // every requested player, including the host, is in the player map from here on
        List<PlayerLaunchDetails.Automatic> launchDetails = launchParameters.stream()
                                                                            .map(parameters -> automaticLaunchDetails(
                                                                                    request, parameters,
                                                                                    Objects.requireNonNull(
                                                                                            playerMap.get(
                                                                                                    parameters.playerId()))))
                                                                            .toList();
        GamePlayer host = Objects.requireNonNull(playerMap.get(request.hostId()));
        GameDetails gameDetails = new GameDetails(new Visibility.Public(Set.of()), null, leaderboard,
                                                  request.gameType(), featuredMod, host,
                                                  new RatingRange(false, null, null));
        return new ServiceGame(gameDetails, launchDetails);
    }

    private static PlayerLaunchDetails.Automatic automaticLaunchDetails(ServiceGameRequest request,
                                                                        ServiceGameRequest.LaunchParameters parameters,
                                                                        GamePlayer player) {
        return new PlayerLaunchDetails.Automatic(parameters.sessionId(), player, request.gameOptions(),
                                                 parameters.mapPosition(), request.playerLaunchParameters().size(),
                                                 parameters.team(), parameters.faction());
    }

    private record ServiceGame(
            GameDetails gameDetails,
            List<PlayerLaunchDetails.Automatic> launchDetails
    ) {}

    private static OutgoingRabbitMQMetadata createOutgoingMetadata(Message<?> message, String fallbackRoutingKey) {
        OutgoingRabbitMQMetadata.Builder builder = OutgoingRabbitMQMetadata.builder();
        message.getMetadata(IncomingRabbitMQMetadata.class)
               .map(IncomingRabbitMQMetadata::getReplyTo)
               .ifPresentOrElse(replyTo -> builder.withRoutingKey(replyTo).withExchange(""),
                                () -> builder.withRoutingKey(fallbackRoutingKey));
        return builder.build();
    }
}
