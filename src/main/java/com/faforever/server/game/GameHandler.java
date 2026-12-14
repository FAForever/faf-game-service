package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.event.GameEvent;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.game.event.GamePlayerEvent;
import com.faforever.server.game.event.GameUpdateEvent;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.LobbyMode;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.PlayerGameFilter;
import com.faforever.server.player.dto.LeaderboardRating;
import io.micrometer.core.instrument.LongTaskTimer;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Event;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

@Slf4j
@Dependent
class GameHandler {

    private static final Duration PLAYER_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration DISCONNECT_GRACE_PERIOD = Duration.ofMinutes(5);

    private final ScheduledExecutorService scheduledExecutorService;

    private final Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter;
    private final Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter;
    private final ExecutorService gpgMessageExecutor;
    private final Event<GameEvent> gameEvent;

    private final GameMetrics gameMetrics;

    private final GameSettings gameSettings;
    private final GameResults gameResults = new GameResults();

    private final InstantSource instantSource;

    private final Lock gameLock = new ReentrantLock();
    /**
     * Concurrent because the lobby filter checks membership without the game lock.
     */
    private final Map<Integer, PlayerConnection> playerConnections = new ConcurrentHashMap<>();
    /**
     * Players who reached the lobby before the host hosted the game, joined once it is hosted.
     */
    private final List<PlayerConnection> waitingForHost = new ArrayList<>();

    private Future<?> allDisconnectedFuture = CompletableFuture.completedFuture(null);

    private final int gameId;
    private final GameDetails details;
    private final LongTaskTimer.Sample gameTimerSample;
    private @Nullable PlayerConnection hostConnection;
    private @Nullable Instant hostedAt;
    private @Nullable Instant launchedAt;
    private volatile State state = State.INITIALIZING;
    private volatile PlayerGameFilter playerGameFilter = PlayerGameFilter.VISIBLE_TO_NONE;
    private volatile GameInfo snapshot;

    GameHandler(GameSetup gameSetup,
                @Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter,
                @Channel("lobby-outbound") Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter,
                @GpgMessageExecutor ExecutorService gpgMessageExecutor, Event<GameEvent> gameEvent,
                @SuppressWarnings("CdiInjectionPointsInspection") ScheduledExecutorService scheduledExecutorService,
                GameSettings gameSettings, GameMetrics gameMetrics, InstantSource instantSource) {
        this.lobbyEmitter = lobbyEmitter;
        this.gpgEmitter = gpgEmitter;
        this.gpgMessageExecutor = gpgMessageExecutor;
        this.gameEvent = gameEvent;
        this.gameSettings = gameSettings;
        this.gameMetrics = gameMetrics;
        this.instantSource = instantSource;
        this.scheduledExecutorService = scheduledExecutorService;
        this.gameId = gameSetup.gameId();
        this.details = gameSetup.details();
        this.gameTimerSample = gameMetrics.startGameTimer(details);
        this.snapshot = createGameInfo();
    }

    int getGameId() {
        return gameId;
    }

    GameDetails getDetails() {
        return details;
    }

    State getState() {
        return state;
    }

    boolean isJoinable() {
        return state == State.LOBBY && details.gameType() instanceof GameType.PlayerControlled;
    }

    boolean passwordMatches(@Nullable String password) {
        return details.password() == null || details.password().equals(password);
    }

    boolean isVisibleToPlayer(int playerId, Function<Leaderboard, @Nullable LeaderboardRating> ratingFunction) {
        return playerGameFilter.isVisible(playerId, ratingFunction);
    }

    GameInfo getGameInfo() {
        return snapshot;
    }

    /**
     * Adds the player to the game and sends them the launch response.
     */
    StartResult startPlayer(PlayerLaunchDetails playerLaunchDetails) {
        return withLock(() -> {
            if (state == State.LIVE || state == State.ENDED) {
                LOG.warn("Trying to start player while game is already started");
                return StartResult.REJECTED;
            }

            GamePlayer player = playerLaunchDetails.player();
            if (playerConnections.containsKey(player.id())) {
                LOG.warn("Player is already part of game");
                return StartResult.ALREADY_IN_GAME;
            }

            long sessionId = playerLaunchDetails.sessionId();
            playerConnections.put(player.id(), new PlayerConnection(player, sessionId, this::scheduleTimeout));

            LOG.debug("Sending launch response with details {}", playerLaunchDetails);
            try {
                lobbyEmitter.send(OutboundGameMessage.forSession(sessionId, launchResponse(playerLaunchDetails)));
                return StartResult.STARTED;
            } catch (RuntimeException e) {
                LOG.warn("Unable to send launch message", e);
                PlayerConnection playerConnection = connectionFor(player.id(), sessionId);
                if (playerConnection != null) {
                    removePlayerConnection(playerConnection);
                }

                return StartResult.REJECTED;
            }
        });
    }

    boolean updatePlayerSession(int playerId, long sessionId) {
        return withLock(() -> {
            if (state == State.ENDED) {
                LOG.warn("Trying to update session when game already ended");
                return false;
            }
            PlayerConnection playerConnection = playerConnections.get(playerId);
            if (playerConnection == null) {
                LOG.warn("Trying to update session for player that is not connected to the game");
                return false;
            }
            playerConnection.sessionId = sessionId;
            playerConnection.connectedToServer = true;
            checkAllGone();
            return true;
        });
    }

    boolean removePlayerSession(long sessionId, int playerId) {
        return withLock(() -> {
            if (state == State.ENDED) {
                LOG.warn("Trying to remove player when game already ended");
                return false;
            }
            PlayerConnection playerConnection = connectionFor(playerId, sessionId);
            if (playerConnection == null) {
                LOG.debug("Trying to disconnect session for player session that is not connected to the game");
                return false;
            }

            playerConnection.connectedToServer = false;
            checkAllGone();
            return true;
        });
    }

    void accept(InboundGPGMessage<GPGMessage.Client> message) {
        try {
            gpgMessageExecutor.execute(() -> withLock(() -> processGPGMessage(message)));
        } catch (RejectedExecutionException e) {
            try (var _ = MDC.putCloseable(MDCInterceptor.GAME_ID, String.valueOf(gameId))) {
                if (gpgMessageExecutor.isShutdown()) {
                    LOG.info("Dropping gpg message queued after game closed");
                } else {
                    LOG.warn("Unable to queue gpg message due to full capacity");
                    gameMetrics.gpgMessageDropped();
                }
            }
        }
    }

    void closeGame() {
        withLock(() -> {
            State stateAtEnd = state;
            if (stateAtEnd == State.ENDED) {
                LOG.info("Game already closed");
                return;
            }
            state = State.ENDED;

            gameTimerSample.stop();
            gameMetrics.recordGameEnd(details, stateAtEnd);

            releaseAllPlayers();
            allDisconnectedFuture.cancel(false);

            publishUpdate();

            gpgMessageExecutor.shutdown();

            switch (stateAtEnd) {
                case INITIALIZING -> {
                    LOG.info("Game cancelled pre initialization");
                    gameEvent.fire(new GameLifecycleEvent.Cancelled(gameId));
                }
                case LOBBY -> {
                    LOG.info("Game cancelled pre launch");
                    gameEvent.fire(new GameLifecycleEvent.Cancelled(gameId));
                }
                case LIVE -> {
                    LOG.info("Game finished normally");
                    GameFinishStats finishStats = gameResults.computeFinishStats(gameSettings.getGamePlayerStats());
                    gameEvent.fire(new GameLifecycleEvent.Finished(gameId, details, instantSource.instant(),
                                                                   finishStats));
                }
            }
        });
    }

    private void processGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        try (var _ = MDC.putCloseable(MDCInterceptor.SESSION_ID, String.valueOf(message.sessionId()));
             var _ = MDC.putCloseable(MDCInterceptor.PLAYER_ID, String.valueOf(message.playerId()));
             var _ = MDC.putCloseable(MDCInterceptor.GAME_ID, String.valueOf(gameId))) {
            gameMetrics.timeGpgMessage(message.message().content().getClass().getSimpleName(),
                                       () -> handleGPGMessage(message));
        } catch (RuntimeException e) {
            LOG.warn("Unable to process gpg message", e);
        }
    }

    private void handleGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        LOG.debug("Received gpg message: {}", message.message().content());
        if (state == State.ENDED) {
            LOG.warn("GPG message received after game ended: {}", message);
            return;
        }
        int playerId = message.playerId();
        if (!playerConnections.containsKey(playerId)) {
            throw new IllegalStateException("GPG message received for player not associated with game");
        }

        PlayerConnection playerConnection = connectionFor(playerId, message.sessionId());
        if (playerConnection == null) {
            LOG.warn("Received gpg message for player session different from registered session");
            return;
        }

        boolean isHost = isHost(playerConnection);
        switch (message.message().content()) {
            case GPGMessage.Client.GameSetting gameSetting when isHost -> handleGameSetting(gameSetting);
            case GPGMessage.Client.GameSetting gameSetting ->
                    LOG.warn("Game setup message received from non host {}", gameSetting);
            case GPGMessage.EnforceRating _ -> {}
            case GPGMessage.Bottleneck bottleneck -> LOG.debug("Bottleneck detected: {}", bottleneck);
            case GPGMessage.BottleneckCleared _ -> LOG.debug("Bottleneck cleared");
            case GPGMessage.Desync _ -> gameResults.recordDesync();
            case GPGMessage.Disconnected disconnected -> LOG.debug("Player disconnected: {}", disconnected);
            case GPGMessage.GameEnded _ -> removePlayerConnection(playerConnection);
            case GPGMessage.GameFull _ -> LOG.debug("Game is full");
            case GPGMessage.GameResult gameResult -> gameResults.handleGameResults(playerId, gameResult);
            case GPGMessage.GameState(GPGMessage.GameState.Value messageValue) -> {
                switch (messageValue) {
                    case GPGMessage.GameState.Value.Known.IDLE -> {}
                    case GPGMessage.GameState.Value.Known.LOBBY -> onPlayerReachedLobby(playerConnection);
                    case GPGMessage.GameState.Value.Known.LAUNCHING -> {
                        if (!isHost) {
                            LOG.debug("Non host launching");
                            return;
                        }

                        if (state != State.LOBBY) {
                            LOG.warn("Tried to launch game that is not in lobby state");
                            return;
                        }

                        LOG.info("Launching game");
                        onLaunch();
                    }
                    case GPGMessage.GameState.Value.Known.ENDED -> {
                        LOG.info("Game closed");
                        removePlayerConnection(playerConnection);
                    }
                    case GPGMessage.GameState.Value.Unknown(String unknownState) ->
                            LOG.warn("Unknown game state received {}", unknownState);
                }
            }
            case GPGMessage.IceMsg(int receiverId, String iceMessage) ->
                    forwardIceMessage(receiverId, iceMessage, playerId);
            case GPGMessage.JsonStats(JsonStatsPayload jsonStats) -> LOG.info("Stats: {}", jsonStats);
            case GPGMessage.LaunchStatus launchStatus -> LOG.info("Launch status: {}", launchStatus.status());
            case GPGMessage.OperationComplete operationComplete ->
                    LOG.info("Operation complete: {}", operationComplete);
            case GPGMessage.Rehost _ -> LOG.info("Game rehost requested");
            case GPGMessage.TeamkillHappened teamkillHappened -> LOG.info("Teamkill happened: {}", teamkillHappened);
            case GPGMessage.TeamkillReport teamkillReport -> LOG.info("Teamkill reported: {}", teamkillReport);
            case GPGMessage.Chat _ -> {}
            case GPGMessage.Beat _ -> {}
            case GPGMessage.DisconnectedPeer _ -> {}
            case GPGMessage.EstablishedPeer _ -> {}
            case GPGMessage.ProcessNatPacket _ -> {}
            case GPGMessage.XMLStats _ -> {}
            case GPGMessage.Unknown unknown -> LOG.info("Received unknown GPG message: {}", unknown);
            case GPGMessage.Invalid invalid -> LOG.info("Received invalid GPG message: {}", invalid);
        }
    }

    private void forwardIceMessage(int receiverId, String iceMessage, int playerId) {
        PlayerConnection receiver = playerConnections.get(receiverId);
        if (receiver == null) {
            LOG.debug("ICE message for player {} not in game", receiverId);
            return;
        }

        LOG.debug("ICE message for player {}: {}", receiverId, iceMessage);
        sendGpg(receiver, new GPGMessage.IceMsg(playerId, iceMessage));
    }

    private void handleGameSetting(GPGMessage.Client.GameSetting gameSetting) {
        if (state != State.LOBBY) {
            LOG.warn("Game setup received not while not in lobby");
            return;
        }

        gameSettings.processGameSetting(gameSetting);
        publishUpdate();
    }

    private void onPlayerReachedLobby(PlayerConnection playerConnection) {
        if (playerConnection.connectedToGame) {
            LOG.warn("Connecting player to game already marked as connected to game");
            return;
        }
        playerConnection.connectedToGame = true;
        playerConnection.stopTimeout();
        publishUpdate();

        if (isHost(playerConnection)) {
            LOG.info("Hosting game");
            sendGpg(playerConnection, new GPGMessage.HostGame(gameSettings.getMapFolderName()));
            hostConnection = playerConnection;
            onHosted();
            List<PlayerConnection> joiners = List.copyOf(waitingForHost);
            waitingForHost.clear();
            joiners.forEach(this::joinPeers);
        } else if (hostConnection != null) {
            joinPeers(playerConnection);
        } else {
            waitingForHost.add(playerConnection);
        }
    }

    private void onHosted() {
        if (state != State.INITIALIZING) {
            LOG.warn("Tried marking game as hosted that is already hosted");
            return;
        }
        hostedAt = instantSource.instant();
        state = State.LOBBY;
        playerGameFilter = GameListings.createFilter(details, playerConnections::containsKey);
        publishUpdate();
    }

    private void onLaunch() {
        launchedAt = instantSource.instant();
        state = State.LIVE;
        playerGameFilter = PlayerGameFilter.VISIBLE_TO_ALL;
        publishUpdate();

        GameLaunchStats launchStats = gameSettings.createGameStats();
        gameEvent.fire(new GameLifecycleEvent.Launched(gameId, details, instantSource.instant(), launchStats));
    }

    private void joinPeers(PlayerConnection joiner) {
        PlayerConnection host = Objects.requireNonNull(hostConnection);
        LOG.info("Joining player {} to game", joiner.player.id());

        sendGpg(joiner, new GPGMessage.JoinGame(host.player.name(), host.player.id()));
        sendGpg(host, new GPGMessage.ConnectToPeer(joiner.player.name(), joiner.player.id(), true));
        playerConnections.values()
                         .stream()
                         .filter(peer -> peer != host && peer != joiner && peer.connectedToPeers)
                         .forEach(peer -> {
                             sendGpg(joiner, new GPGMessage.ConnectToPeer(peer.player.name(), peer.player.id(), true));
                             sendGpg(peer, new GPGMessage.ConnectToPeer(joiner.player.name(), joiner.player.id(),
                                                                        false));
                         });
        joiner.connectedToPeers = true;
    }

    private void tellWaitingPlayersHostLeft() {
        waitingForHost.forEach(waiting -> lobbyEmitter.send(OutboundGameMessage.forSession(
                waiting.sessionId, new GameMessage.GameJoinFailed(null, "host_left_game", gameId))));
        waitingForHost.clear();
    }

    private void removePlayerConnection(PlayerConnection playerConnection) {
        playerConnection.stopTimeout();
        int playerId = playerConnection.player.id();
        if (!playerConnections.remove(playerId, playerConnection)) {
            LOG.warn("Tried removing player connection that was no longer associated with player id");
            return;
        }

        waitingForHost.remove(playerConnection);
        if (isHost(playerConnection) && hostConnection == null) {
            LOG.warn("Host left before hosting the game");
            closeGame();
        }

        playerConnections.values()
                         .stream()
                         .filter(peer -> peer.connectedToGame)
                         .forEach(peer -> sendGpg(peer, new GPGMessage.DisconnectFromPeer(playerId)));
        gameEvent.fire(new GamePlayerEvent.Left(gameId, playerId));

        if (state == State.LOBBY) {
            gameSettings.removePlayer(playerId);
        }
        publishUpdate();

        checkAllGone();
    }

    private void releaseAllPlayers() {
        tellWaitingPlayersHostLeft();
        Set<PlayerConnection> remainingConnections = Set.copyOf(playerConnections.values());
        playerConnections.clear();
        remainingConnections.forEach(playerConnection -> {
            playerConnection.stopTimeout();
            gameEvent.fire(new GamePlayerEvent.Left(gameId, playerConnection.player.id()));
        });
    }

    private void checkAllGone() {
        if (state == State.ENDED) {
            return;
        }

        List<PlayerConnection> requiredConnections = requiredConnections();
        if (requiredConnections.isEmpty()) {
            closeGame();
            return;
        }

        if (!noneConnectedToServer(requiredConnections)) {
            allDisconnectedFuture.cancel(false);
            return;
        }

        if (allDisconnectedFuture.isDone()) {
            allDisconnectedFuture = scheduledExecutorService.schedule(() -> withLock(() -> {
                if (state != State.ENDED && noneConnectedToServer(requiredConnections())) {
                    closeGame();
                }
            }), DISCONNECT_GRACE_PERIOD.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /**
     * The players the game cannot go on without: the host while in the lobby, or every player otherwise. Must be called
     * with the game lock held.
     */
    private List<PlayerConnection> requiredConnections() {
        if (state == State.LOBBY) {
            return Stream.ofNullable(playerConnections.get(details.host().id())).toList();
        }
        return List.copyOf(playerConnections.values());
    }

    private static boolean noneConnectedToServer(Collection<PlayerConnection> connections) {
        return connections.stream().noneMatch(connection -> connection.connectedToServer);
    }

    private Future<?> scheduleTimeout(PlayerConnection playerConnection) {
        return scheduledExecutorService.schedule(() -> withLock(() -> {
            if (!playerConnection.connectedToGame && state != State.ENDED) {
                removePlayerConnection(playerConnection);
            }
        }), PLAYER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private @Nullable PlayerConnection connectionFor(int playerId, long sessionId) {
        PlayerConnection playerConnection = playerConnections.get(playerId);
        return playerConnection != null && playerConnection.sessionId == sessionId ? playerConnection : null;
    }

    private boolean isHost(PlayerConnection playerConnection) {
        return playerConnection.player.id() == details.host().id();
    }

    private void sendGpg(PlayerConnection receiver, GPGMessage.Server message) {
        gpgEmitter.send(OutboundGPGMessage.forSession(receiver.sessionId, message));
    }

    private GameMessage.GameLaunchResponse launchResponse(PlayerLaunchDetails playerLaunchDetails) {
        GameType gameType = details.gameType();
        LobbyMode lobbyMode = gameType instanceof GameType.PlayerControlled ?
                              LobbyMode.DEFAULT_LOBBY :
                              LobbyMode.AUTO_LOBBY;
        return new GameMessage.GameLaunchResponse(gameId, gameSettings.getGameTitle(),
                                                  details.featuredMod().technicalName(), lobbyMode, gameType,
                                                  details.leaderboard().technicalName(),
                                                  gameSettings.getMapFolderName(), playerLaunchDetails.mapPosition(),
                                                  playerLaunchDetails.expectedPlayers(),
                                                  playerLaunchDetails.gameOptions(), playerLaunchDetails.team(),
                                                  playerLaunchDetails.faction());
    }

    private GameInfo createGameInfo() {
        return withLock(() -> GameListings.createGameInfo(gameId, details, state, gameSettings, this::connectedPlayer,
                                                          hostedAt, launchedAt));
    }

    private @Nullable GamePlayer connectedPlayer(int playerId) {
        PlayerConnection playerConnection = playerConnections.get(playerId);
        return playerConnection != null && playerConnection.connectedToGame ? playerConnection.player : null;
    }

    private void publishUpdate() {
        snapshot = createGameInfo();
        gameEvent.fire(new GameUpdateEvent(snapshot, playerGameFilter));
    }

    private void withLock(Runnable action) {
        withLock(() -> {
            action.run();
            return null;
        });
    }

    private <T extends @Nullable Object> T withLock(Supplier<T> supplier) {
        gameLock.lock();
        try {
            return supplier.get();
        } finally {
            gameLock.unlock();
        }
    }

    enum StartResult {
        STARTED,
        ALREADY_IN_GAME,
        REJECTED
    }

    enum State {
        INITIALIZING, LOBBY, LIVE, ENDED
    }

    /**
     * How one player is connected to the game. Only read and changed with the game lock held.
     */
    private static final class PlayerConnection {
        private final GamePlayer player;
        private final Future<?> timeoutFuture;

        private long sessionId;
        private boolean connectedToGame;
        private boolean connectedToPeers;
        private boolean connectedToServer = true;

        private PlayerConnection(GamePlayer player, long sessionId,
                                 Function<PlayerConnection, Future<?>> timeoutScheduler) {
            this.player = player;
            this.sessionId = sessionId;
            this.timeoutFuture = timeoutScheduler.apply(this);
        }

        private void stopTimeout() {
            timeoutFuture.cancel(false);
        }
    }
}
