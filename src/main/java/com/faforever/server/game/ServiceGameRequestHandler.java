package com.faforever.server.game;

import com.faforever.server.game.PlayerGameState.StartId;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.interceptor.cdi.MDCInterceptor.MDCScope;
import com.faforever.server.interceptor.cdi.MDCPopulated;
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
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.eclipse.microprofile.reactive.messaging.Message;
import org.eclipse.microprofile.reactive.messaging.Outgoing;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@ApplicationScoped
class ServiceGameRequestHandler {

    private final GameRegistry gameRegistry;
    private final PlayerGameStateRegistry playerGameStates;
    private final GameObjectRepository gameObjectRepository;
    private final ExecutorService launchExecutor;

    ServiceGameRequestHandler(GameRegistry gameRegistry, PlayerGameStateRegistry playerGameStates,
                              GameObjectRepository gameObjectRepository,
                              @GameLaunchExecutor ExecutorService launchExecutor) {
        this.gameRegistry = gameRegistry;
        this.playerGameStates = playerGameStates;
        this.gameObjectRepository = gameObjectRepository;
        this.launchExecutor = launchExecutor;
    }

    /// Request from a service to lock or unlock a player for a service controlled game type, so that the player cannot
    /// host, join or be launched into any other game while the service prepares a game for them.
    ///
    /// A lock ends when it expires, when it is released, when the player's session ends, or when a
    /// [ServiceGameRequest] for the player is processed. A launch request consumes the lock even if the launch is
    /// rejected; see [handleServiceLaunchRequest] for details.
    @Incoming("player-lock-request")
    @Outgoing("player-lock-response")
    @Timed(value = "faf.player.lock.handle", histogram = true)
    @RunOnVirtualThread
    @MDCPopulated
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

        LOG.info("{} {} of the {} lock", accepted ? "Accepted" : "Rejected",
                 request.action().getClass().getSimpleName().toLowerCase(Locale.ROOT), gameType);
        PlayerLockResponse.State state = accepted ?
                                         new PlayerLockResponse.State.Accepted() :
                                         new PlayerLockResponse.State.Rejected();
        String fallbackRoutingKey = accepted ? "player.lock.accepted" : "player.lock.rejected";
        return message.withPayload(new PlayerLockResponse(request.requestId(), state))
                      .addMetadata(createOutgoingMetadata(message, fallbackRoutingKey));
    }

    /// Request from a service (e.g. the matchmaker) to launch a game for a set of players.
    ///
    /// Every player must either have no game state or hold a [player lock][PlayerLockRequest] for
    /// the requests gameType. A launch request consumes the locks of the players it covers, whatever the outcome:
    ///
    /// - **Accepted:** each lock is replaced by the player's launching state and then by their in-game state.
    /// - **Rejected** (a player is unavailable, or the leaderboard, featured mod, players or host cannot be resolved),
    ///   **response not delivered**, or **a player fails to launch after acceptance**: the locks are _not_ restored. The
    ///   service learns of a failure after acceptance through a game launch failure for the returned game id.
    ///
    /// Every player is checked before a rejection, so a rejected request releases the locks of all its players that
    /// held one for gameType. Acquire the locks again before retrying the launch.
    @Incoming("game-launch-request")
    @Outgoing("game-launch-response")
    @Timed(value = "faf.game.launch", histogram = true)
    @Counted(value = "faf.games.action", extraTags = {"type", "service-launch"})
    @RunOnVirtualThread
    @MDCPopulated
    Message<ServiceGameResponse> handleServiceLaunchRequest(Message<ServiceGameRequest> message) {
        ServiceGameRequest request = message.getPayload();
        GameType.ServiceControlled gameType = request.gameType();
        StartId startId = new StartId.Service(request.requestId());
        Set<Integer> playerIds = request.playerLaunchParameters()
                                        .stream()
                                        .map(ServiceGameRequest.LaunchParameters::playerId)
                                        .collect(Collectors.toSet());

        LOG.info("Requested launch of a {} game for players {}", gameType, playerIds);
        ServiceGame serviceGame = prepareServiceGame(request, playerIds);
        if (serviceGame == null ||
            !playerIds.stream().allMatch(playerId -> playerGameStates.tryPrepareStart(playerId, gameType, startId))) {
            if (serviceGame != null) {
                LOG.info("Rejected launch, not every player is available: {}",
                         playerGameStates.describeStates(playerIds));
            }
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
        gameHandler.initializeServiceRequestSettings(request.gameOptions(), request.playerLaunchParameters());
        LOG.info("Accepted launch as game {}", gameHandler.getGameId());

        Runnable abortLaunch = () -> {
            gameHandler.closeGame();
            playerIds.forEach(playerId -> playerGameStates.cancelStart(playerId, startId));
        };

        // The connector acks and nacks on a Vert.x event loop, which must not wait for the game lock and where the MDC
        // can't hold values, so the players are started on a virtual thread
        return message.withPayload(new ServiceGameResponse(request.requestId(),
                                                           new ServiceGameResponse.State.Accepted(
                                                                   gameHandler.getGameId())))
                      .withAck(() -> runForLaunch(request, () -> {
                          if (!serviceGame.launchDetails()
                                          .stream()
                                          .allMatch(details -> tryStart(gameHandler, details, startId))) {
                              LOG.warn("Aborting launch of game {}, not every player could be started",
                                       gameHandler.getGameId());
                              abortLaunch.run();
                          }
                      }).thenCompose(_ -> message.ack()))
                      .withNack(throwable -> runForLaunch(request, () -> {
                          LOG.warn("Aborting launch of game {}, the response was not delivered",
                                   gameHandler.getGameId(), throwable);
                          abortLaunch.run();
                      }).thenCompose(_ -> message.nack(throwable)))
                      .addMetadata(createOutgoingMetadata(message, "game.launch.accepted"));
    }

    /// Starts the player like [PlayerGameStateRegistry#start], counting a failure to start them as not started.
    private boolean tryStart(GameHandler gameHandler, PlayerLaunchDetails.Automatic details, StartId startId) {
        try {
            return playerGameStates.start(gameHandler, details, startId);
        } catch (RuntimeException e) {
            LOG.error("Unable to start player {} in game {}", details.player().id(), gameHandler.getGameId(), e);
            return false;
        }
    }

    /// Runs `action` on the launch executor with the request id in the MDC. The returned stage completes normally even
    /// if `action` fails, so the incoming request is still acknowledged.
    private CompletableFuture<Void> runForLaunch(ServiceGameRequest request, Runnable action) {
        return CompletableFuture.runAsync(() -> {
            try (MDCScope _ = MDCScope.of(MDCInterceptor.REQUEST_ID, request.requestId())) {
                action.run();
            } catch (RuntimeException e) {
                LOG.error("Unable to finish launching the game", e);
            }
        }, launchExecutor);
    }

    /// Loads everything needed to create the requested game, without touching any player's state.
    ///
    /// @return the game to create, or null if the request is invalid
    private @Nullable ServiceGame prepareServiceGame(ServiceGameRequest request, Set<Integer> playerIds) {
        Collection<ServiceGameRequest.LaunchParameters> launchParameters = request.playerLaunchParameters();
        if (playerIds.size() != launchParameters.size()) {
            LOG.warn("Rejected launch, duplicate players found in launch parameters: {}", launchParameters);
            return null;
        }

        if (!playerIds.contains(request.hostId())) {
            LOG.warn("Rejected launch, host {} is not one of the launched players {}", request.hostId(), playerIds);
            return null;
        }

        Leaderboard leaderboard = gameObjectRepository.loadLeaderboard(request.leaderboardId());
        if (leaderboard == null) {
            LOG.warn("Rejected launch, unable to find leaderboard {}", request.leaderboardId());
            return null;
        }

        FeaturedMod featuredMod = gameObjectRepository.loadFeaturedMod(request.featuredModId());
        if (featuredMod == null) {
            LOG.warn("Rejected launch, unable to find featured mod {}", request.featuredModId());
            return null;
        }

        Map<Integer, GamePlayer> playerMap = playerIds.stream()
                                                      .map(gameObjectRepository::loadPlayer)
                                                      .filter(Objects::nonNull)
                                                      .collect(Collectors.toMap(GamePlayer::id,
                                                                                Function.identity()));
        if (!playerMap.keySet().equals(playerIds)) {
            LOG.warn("Rejected launch, loaded players do not match requested players: Found {}, Wanted {}",
                     playerMap.keySet(),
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
