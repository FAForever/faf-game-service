package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.game.instance.GameHandlerFactory;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.message.service.ServiceGameRequest;
import com.faforever.server.player.event.PlayerSessionLifecycleEvent;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@ApplicationScoped
class GameRegistry {

    private final Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter;

    private final GameRegistryRepository gameRegistryRepository;
    private final GameHandlerFactory gameHandlerFactory;
    private final GameMetrics gameMetrics;

    private final Map<Integer, GameHandler> games = new ConcurrentHashMap<>();
    private final AtomicInteger gameCounter = new AtomicInteger();

    GameRegistry(@Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.GameInfoList>> outboundEmitter,
                 GameRegistryRepository gameRegistryRepository, GameHandlerFactory gameHandlerFactory,
                 GameMetrics gameMetrics) {
        this.outboundEmitter = outboundEmitter;
        this.gameRegistryRepository = gameRegistryRepository;
        this.gameHandlerFactory = gameHandlerFactory;
        this.gameMetrics = gameMetrics;
    }

    @PostConstruct
    void initialize() {
        gameCounter.set(gameRegistryRepository.findMaxGameId().orElse(1));
    }

    GameHandler create(String title, String mapName, GameDetails gameDetails) {
        int gameId = gameCounter.incrementAndGet();
        GameHandler gameHandler = gameHandlerFactory.create(gameId, title, mapName, gameDetails);
        return register(gameHandler, title, mapName);
    }

    GameHandler createServiceGame(ServiceGameRequest request, GameDetails gameDetails) {
        int gameId = gameCounter.incrementAndGet();
        GameHandler gameHandler = gameHandlerFactory.createServiceGame(gameId, request, gameDetails);
        return register(gameHandler, request.gameTitle(), request.mapName());
    }

    private GameHandler register(GameHandler gameHandler, String title, String mapName) {
        GameDetails gameDetails = gameHandler.getDetails();
        games.put(gameHandler.getGameId(), gameHandler);
        LOG.info("Created {} game {} '{}' on map {} with featured mod {} hosted by player {}",
                 gameDetails.gameType(), gameHandler.getGameId(), title, mapName,
                 gameDetails.featuredMod().technicalName(), gameDetails.host().id());
        return gameHandler;
    }

    GameHandler restore(GameSnapshot snapshot) {
        int gameId = snapshot.gameId();
        if (games.containsKey(gameId)) {
            throw new IllegalStateException("Game %d already exists".formatted(gameId));
        }

        gameCounter.accumulateAndGet(gameId, Math::max);
        GameHandler gameHandler = gameHandlerFactory.restore(snapshot);
        games.put(gameId, gameHandler);
        // Restoring can close the game before it was registered, so the close missed it and it is removed here
        if (gameHandler.getState() == GameHandlerState.ENDED && games.remove(gameId, gameHandler)) {
            LOG.info("Game {} closed while being restored", gameId);
            gameHandlerFactory.destroy(gameHandler);
        }
        return gameHandler;
    }

    @Nullable GameHandler get(int gameId) {
        return games.get(gameId);
    }

    boolean contains(int gameId) {
        return games.containsKey(gameId);
    }

    void onGameClosed(@Observes @Priority(Interceptor.Priority.PLATFORM_BEFORE) GameLifecycleEvent.Closed event) {
        GameHandler removed = games.remove(event.gameId());
        if (removed == null) {
            // A game closed while being restored isn't registered yet, and restore removes it instead
            LOG.debug("Closed game {} is not in the game registry", event.gameId());
            return;
        }
        gameHandlerFactory.destroy(removed);
    }

    void onPlayerNewSession(@Observes PlayerSessionLifecycleEvent.New event) {
        GameMessage.GameInfoList visibleGames = games.values()
                                                     .stream()
                                                     .flatMap(gameHandler -> Stream.ofNullable(
                                                             gameHandler.getGameInfoVisibleTo(
                                                                     event.playerId(),
                                                                     leaderboard -> event.initialRatings()
                                                                                         .get(leaderboard.id()))))
                                                     .collect(Collectors.collectingAndThen(Collectors.toSet(),
                                                                                           GameMessage.GameInfoList::new));
        outboundEmitter.send(OutboundGameMessage.forSession(event.sessionId(), visibleGames));
    }

    @Scheduled(every = "15s", skipExecutionIf = Scheduled.ApplicationNotRunning.class,
               concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @RunOnVirtualThread
    void updateGameMultiGauge() {
        gameMetrics.updateActiveGames(List.copyOf(games.values()));
    }
}
