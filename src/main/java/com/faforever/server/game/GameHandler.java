package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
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
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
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
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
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

@Slf4j
@Dependent
class GameHandler {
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
    private final Map<Integer, PlayerConnection> playerConnections = new ConcurrentHashMap<>();
    private final CompletableFuture<PlayerConnection> hostConnectedFuture = new CompletableFuture<>();

    private Future<?> allDisconnectedFuture = CompletableFuture.completedFuture(null);

    private @Nullable Integer gameId;
    private @Nullable GameDetails details;
    private LongTaskTimer.@Nullable Sample gameTimerSample;
    private @Nullable Instant hostedAt;
    private @Nullable Instant launchedAt;
    private volatile State state = State.INITIALIZING;
    private volatile PlayerGameFilter playerGameFilter = PlayerGameFilter.VISIBLE_TO_NONE;
    private volatile @Nullable GameInfo snapshot;
    private int desyncs;

    GameHandler(@Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter,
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
        hostConnectedFuture.whenComplete((_, exception) -> {
            if (exception != null) {
                LOG.warn("Host failed to connect", exception);
                closeGame();
            }
        });
    }

    void initialize(int gameId, String title, String mapName, GameDetails gameDetails) {
        withLock(() -> {
            this.gameId = gameId;
            this.details = gameDetails;
            gameSettings.setMapName(mapName);
            gameSettings.setTitle(title);
            this.gameTimerSample = gameMetrics.startGameTimer(gameDetails);
            this.snapshot = createGameInfo();
        });
    }

    private PlayerGameFilter createFilter() {
        GameDetails details = Objects.requireNonNull(this.details);
        Visibility visibility = details.visibility();
        RatingRange ratingRange = details.ratingRange();
        Leaderboard leaderboard = details.leaderboard();

        if (!ratingRange.shouldEnforce() &&
            visibility instanceof Visibility.Public(Collection<Integer> foeIds) &&
            foeIds.isEmpty()) {
            return PlayerGameFilter.VISIBLE_TO_ALL;
        }

        return (playerId, ratingFunction) -> {
            if (playerConnections.containsKey(playerId)) {
                return true;
            }

            if (!visibility.isVisibleTo(playerId)) {
                return false;
            }

            LeaderboardRating leaderboardRating = ratingFunction.apply(leaderboard);
            return ratingRange.inRange(leaderboardRating == null ? 0d : leaderboardRating.displayedRating());
        };
    }

    int getGameId() {
        return Objects.requireNonNull(gameId);
    }

    GameDetails getDetails() {
        return Objects.requireNonNull(details);
    }

    State getState() {
        return state;
    }

    private GameInfo createGameInfo() {
        return withLock(() -> {
            GameStatus gameStatus = switch (state) {
                case LOBBY -> GameStatus.OPEN;
                case LIVE -> GameStatus.PLAYING;
                case INITIALIZING, ENDED -> GameStatus.CLOSED;
            };
            Set<GameInfo.Team> teamIds = new HashSet<>();
            Map<Integer, Set<String>> teams = new HashMap<>();

            gameSettings.getTeamPlayerMap().forEach((teamId, playerIds) -> {
                Set<String> teamPlayerNames = new HashSet<>(playerIds.size());
                Set<Integer> teamPlayerIds = new HashSet<>(playerIds.size());
                playerIds.stream()
                         .map(playerConnections::get)
                         .filter(Objects::nonNull)
                         .filter(PlayerConnection::isConnectedToGame)
                         .map(PlayerConnection::getPlayer)
                         .forEach(player -> {
                             teamPlayerNames.add(player.name());
                             teamPlayerIds.add(player.id());
                         });
                teams.put(teamId, teamPlayerNames);
                teamIds.add(new GameInfo.Team(teamId, teamPlayerIds));
            });

            int numActivePlayers = (int) teamIds.stream()
                                                .filter(team -> team.teamId() > 0)
                                                .map(GameInfo.Team::playerIds)
                                                .mapToLong(Collection::size)
                                                .sum();

            GameDetails details = Objects.requireNonNull(this.details);
            RatingRange ratingRange = details.ratingRange();
            GameVisibility visibility = switch (details.visibility()) {
                case Visibility.Private _ -> GameVisibility.PRIVATE;
                case Visibility.Public _ -> GameVisibility.PUBLIC;
            };
            return new GameInfo(Objects.requireNonNull(gameId), gameSettings.getGameTitle(), details.host().name(),
                                details.gameType(), gameSettings.getNumSlots(), numActivePlayers, visibility,
                                details.password() != null, gameStatus, details.featuredMod().technicalName(),
                                details.leaderboard().technicalName(), gameSettings.getSimMods(),
                                gameSettings.getMapFolderName(), hostedAt,
                                launchedAt == null ? null : launchedAt.getEpochSecond(), ratingRange.min(),
                                ratingRange.max(), ratingRange.enforce(), teams, teamIds);
        });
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

            long sessionId = playerLaunchDetails.sessionId();
            GamePlayer player = playerLaunchDetails.player();
            if (playerConnections.containsKey(player.id())) {
                LOG.warn("Player is already part of game");
                return StartResult.ALREADY_IN_GAME;
            }

            playerConnections.put(player.id(), new PlayerConnection(player, sessionId));

            LOG.debug("Sending launch response with details {}", playerLaunchDetails);

            GameDetails details = Objects.requireNonNull(this.details);
            GameType gameType = details.gameType();
            LobbyMode lobbyMode = gameType instanceof GameType.PlayerControlled ?
                                  LobbyMode.DEFAULT_LOBBY :
                                  LobbyMode.AUTO_LOBBY;
            Integer gameId = Objects.requireNonNull(this.gameId);
            GameMessage.GameLaunchResponse gameLaunchResponse = new GameMessage.GameLaunchResponse(gameId,
                                                                                                   gameSettings.getGameTitle(),
                                                                                                   details.featuredMod()
                                                                                                          .technicalName(),
                                                                                                   lobbyMode, gameType,
                                                                                                   details.leaderboard()
                                                                                                          .technicalName(),
                                                                                                   gameSettings.getMapFolderName(),
                                                                                                   playerLaunchDetails.mapPosition(),
                                                                                                   playerLaunchDetails.expectedPlayers(),
                                                                                                   playerLaunchDetails.gameOptions(),
                                                                                                   playerLaunchDetails.team(),
                                                                                                   playerLaunchDetails.faction());


            try {
                lobbyEmitter.send(OutboundGameMessage.forSession(sessionId, gameLaunchResponse));
                return StartResult.STARTED;
            } catch (RuntimeException e) {
                LOG.warn("Unable to send launch message", e);
                PlayerConnection playerConnection = playerConnections.get(player.id());
                if (playerConnection != null && playerConnection.getSessionId() == sessionId) {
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
            playerConnection.setSessionId(sessionId);
            playerConnection.setConnectedToServer(true);
            return true;
        });
    }

    boolean removePlayerSession(long sessionId, int playerId) {
        return withLock(() -> {
            if (state == State.ENDED) {
                LOG.warn("Trying to remove player when game already ended");
                return false;
            }
            PlayerConnection playerConnection = playerConnections.get(playerId);
            if (playerConnection == null || playerConnection.getSessionId() != sessionId) {
                LOG.debug("Trying to disconnect session for player session that is not connected to the game");
                return false;
            }

            playerConnection.setConnectedToServer(false);
            return true;
        });
    }

    boolean isJoinable() {
        return state == State.LOBBY && details != null && details.gameType() instanceof GameType.PlayerControlled;
    }

    boolean passwordMatches(@Nullable String password) {
        return details != null && (details.password() == null || details.password().equals(password));
    }

    boolean isVisibleToPlayer(int playerId, Function<Leaderboard, @Nullable LeaderboardRating> ratingFunction) {
        return playerGameFilter.isVisible(playerId, ratingFunction);
    }

    GameInfo getGameInfo() {
        return Objects.requireNonNull(snapshot);
    }

    void accept(InboundGPGMessage<GPGMessage.Client> message) {
        try {
            gpgMessageExecutor.execute(() -> withLock(() -> processGPGMessage(message)));
        } catch (RejectedExecutionException e) {
            MDC.put(MDCInterceptor.GAME_ID, String.valueOf(gameId));
            if (gpgMessageExecutor.isShutdown()) {
                LOG.info("Dropping gpg message queued after game closed");
            } else {
                LOG.warn("Unable to queue gpg message due to full capacity");
                gameMetrics.gpgMessageDropped();
            }
            MDC.remove(MDCInterceptor.GAME_ID);
        }
    }

    private void processGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        MDC.put(MDCInterceptor.SESSION_ID, String.valueOf(message.sessionId()));
        MDC.put(MDCInterceptor.PLAYER_ID, String.valueOf(message.playerId()));
        MDC.put(MDCInterceptor.GAME_ID, String.valueOf(gameId));
        try {
            gameMetrics.timeGpgMessage(message.message().content().getClass().getSimpleName(),
                                       () -> handleGPGMessage(message));
        } catch (RuntimeException e) {
            LOG.warn("Unable to process gpg message", e);
        } finally {
            MDC.remove(MDCInterceptor.SESSION_ID);
            MDC.remove(MDCInterceptor.PLAYER_ID);
            MDC.remove(MDCInterceptor.GAME_ID);
        }
    }

    private void handleGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        LOG.debug("Received gpg message: {}", message.message().content());
        if (state == State.ENDED) {
            LOG.warn("GPG message received after game ended: {}", message);
            return;
        }
        long sessionId = message.sessionId();
        int playerId = message.playerId();
        PlayerConnection playerConnection = playerConnections.get(playerId);
        if (playerConnection == null) {
            throw new IllegalStateException("GPG message received for player not associated with game");
        }

        if (playerConnection.getSessionId() != sessionId) {
            LOG.warn("Received gpg message for player session different from registered session");
            return;
        }

        int hostId = Objects.requireNonNull(details).host().id();
        boolean isHost = playerId == hostId;
        switch (message.message().content()) {
            case GPGMessage.Client.GameSetting gameSetting when isHost -> handleGameSetting(gameSetting);
            case GPGMessage.Client.GameSetting gameSetting ->
                    LOG.warn("Game setup message received from non host {}", gameSetting);
            case GPGMessage.EnforceRating _ -> {}
            case GPGMessage.Bottleneck bottleneck -> LOG.debug("Bottleneck detected: {}", bottleneck);
            case GPGMessage.BottleneckCleared _ -> LOG.debug("Bottleneck cleared");
            case GPGMessage.Desync _ -> desyncs++;
            case GPGMessage.Disconnected disconnected -> LOG.debug("Player disconnected: {}", disconnected);
            case GPGMessage.GameEnded _ -> removePlayerConnection(playerConnection);
            case GPGMessage.GameFull _ -> LOG.debug("Game is full");
            case GPGMessage.GameResult gameResult -> gameResults.handleGameResults(playerId, gameResult);
            case GPGMessage.GameState(GPGMessage.GameState.Value messageValue) -> {
                switch (messageValue) {
                    case GPGMessage.GameState.Value.Known.IDLE -> {}
                    case GPGMessage.GameState.Value.Known.LOBBY -> playerConnection.connectToGame();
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

        LOG.debug("ICE message for player {}: {}", receiver.getPlayer().id(), iceMessage);
        gpgEmitter.send(OutboundGPGMessage.forSession(receiver.getSessionId(),
                                                      (GPGMessage.Server) new GPGMessage.IceMsg(playerId, iceMessage)));
    }

    private void handleGameSetting(GPGMessage.Client.GameSetting gameSetting) {
        if (state != State.LOBBY) {
            LOG.warn("Game setup received not while not in lobby");
            return;
        }

        gameSettings.processGameSetup(gameSetting);
        publishUpdate();
    }

    private void onLaunch() {
        launchedAt = instantSource.instant();
        state = State.LIVE;
        playerGameFilter = PlayerGameFilter.VISIBLE_TO_ALL;
        publishUpdate();
        // The rule for closing on disconnects changes from the host to every player
        checkAllGone();

        GameLaunchStats launchStats = gameSettings.createGameStats();
        gameEvent.fire(
                new GameLifecycleEvent.Launched(getGameId(), getDetails(), instantSource.instant(), launchStats));
    }

    private void onHosted() {
        if (state != State.INITIALIZING) {
            LOG.warn("Tried marking game as hosted that is already hosted");
            return;
        }
        hostedAt = instantSource.instant();
        state = State.LOBBY;
        playerGameFilter = createFilter();
        publishUpdate();
    }

    void closeGame() {
        withLock(() -> {
            State stateAtEnd = state;
            if (stateAtEnd == State.ENDED) {
                LOG.info("Game already closed");
                return;
            }
            state = State.ENDED;

            if (gameTimerSample != null) {
                gameTimerSample.stop();
            }
            gameMetrics.recordGameEnd(Objects.requireNonNull(details), stateAtEnd);

            Set.copyOf(playerConnections.values()).forEach(this::removePlayerConnection);
            allDisconnectedFuture.cancel(false);

            publishUpdate();

            gpgMessageExecutor.shutdown();

            switch (stateAtEnd) {
                case INITIALIZING -> {
                    LOG.info("Game cancelled pre initialization");
                    gameEvent.fire(new GameLifecycleEvent.Cancelled(getGameId()));
                }
                case LOBBY -> {
                    LOG.info("Game cancelled pre launch");
                    gameEvent.fire(new GameLifecycleEvent.Cancelled(getGameId()));
                }
                case LIVE -> {
                    LOG.info("Game finished normally");
                    GameFinishStats finishStats = gameResults.computeFinishStats(gameSettings.getGamePlayerStats(),
                                                                                 desyncs);
                    gameEvent.fire(new GameLifecycleEvent.Finished(getGameId(), details, instantSource.instant(),
                                                                   finishStats));
                }
            }
        });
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
        /** The player was added to the game and sent the launch response. */
        STARTED,
        /** The player is already part of the game, so nothing was sent and their connection is unchanged. */
        ALREADY_IN_GAME,
        /** The player was not added because the game is no longer accepting players or the launch could not be sent. */
        REJECTED
    }

    enum State {
        INITIALIZING, LOBBY, LIVE, ENDED
    }

    /**
     * Closes the game if the players it depends on are gone, or schedules it to close if they are only disconnected
     * from the server and do not come back in time. Must be called with the game lock held after any change to the
     * game's players or state.
     */
    private void checkAllGone() {
        if (state == State.ENDED) {
            return;
        }

        boolean dependentPlayersGone = state == State.LOBBY ?
                                       !playerConnections.containsKey(getDetails().host().id()) :
                                       playerConnections.isEmpty();
        if (dependentPlayersGone) {
            closeGame();
            return;
        }

        if (!allRelevantPlayersDisconnected()) {
            allDisconnectedFuture.cancel(false);
            return;
        }

        if (allDisconnectedFuture.isDone()) {
            allDisconnectedFuture = scheduledExecutorService.schedule(() -> withLock(() -> {
                if (allRelevantPlayersDisconnected()) {
                    closeGame();
                }
            }), 5, TimeUnit.MINUTES);
        }
    }

    /**
     * Whether the game should close because the players it depends on are disconnected from the server: the host while
     * in the lobby, or every player once the game has launched. Must be called with the game lock held.
     */
    private boolean allRelevantPlayersDisconnected() {
        if (state == State.LOBBY) {
            PlayerConnection hostConnection = playerConnections.get(getDetails().host().id());
            return hostConnection == null || !hostConnection.isConnectedToServer();
        }

        return playerConnections.values().stream().noneMatch(PlayerConnection::isConnectedToServer);
    }

    private void removePlayerConnection(PlayerConnection playerConnection) {
        playerConnection.stopTimeout();
        if (!playerConnections.remove(playerConnection.getPlayer().id(), playerConnection)) {
            LOG.warn("Tried removing player connection that was no longer associated with player id");
            return;
        }

        if (Objects.equals(playerConnection.getPlayer().id(), getDetails().host().id())) {
            hostConnectedFuture.cancel(false);
        }

        playerConnections.values()
                         .stream()
                         .filter(PlayerConnection::isConnectedToGame)
                         .map(PlayerConnection::getSessionId)
                         .forEach(peerSessionId -> {
                             GPGMessage.Server message = new GPGMessage.DisconnectFromPeer(
                                     playerConnection.getPlayer().id());
                             gpgEmitter.send(OutboundGPGMessage.forSession(peerSessionId, message));
                         });
        int playerId = playerConnection.getPlayer().id();
        gameEvent.fire(new GamePlayerEvent.Left(getGameId(), playerId));

        if (state == State.LOBBY) {
            gameSettings.removePlayer(playerId);
        }
        publishUpdate();

        checkAllGone();
    }

    private class PlayerConnection {
        private static final Duration PLAYER_TIMEOUT = Duration.ofMinutes(2);

        @Getter
        private final GamePlayer player;
        private final Future<?> timeoutFuture;

        @Getter
        @Setter
        private long sessionId;
        @Getter
        private boolean connectedToGame;
        @Getter
        private boolean connectedToPeers;
        @Getter
        private boolean connectedToServer = true;

        private PlayerConnection(GamePlayer player, long sessionId) {
            this.player = player;
            this.sessionId = sessionId;
            this.timeoutFuture = scheduleTimeout();
        }

        private void setConnectedToServer(boolean value) {
            connectedToServer = value;
            checkAllGone();
        }

        /**
         * Moves the player to the given state. Connecting players start timing out; connected and
         * ended players stop.
         */
        private void connectToGame() {
            if (connectedToGame) {
                LOG.warn("Connecting player to game already marked as connected to game");
                return;
            }
            connectedToGame = true;
            stopTimeout();
            publishUpdate();
            if (Objects.equals(player.id(), getDetails().host().id())) {
                LOG.info("Hosting game");
                gpgEmitter.send(OutboundGPGMessage.forSession(sessionId, (GPGMessage.Server) new GPGMessage.HostGame(
                        gameSettings.getMapFolderName())));
                onHosted();
                hostConnectedFuture.complete(this);
            } else {
                hostConnectedFuture.thenAccept(hostConnection -> withLock(() -> {
                    if (playerConnections.get(player.id()) != this) {
                        return;
                    }
                    LOG.info("Joining game");

                    gpgEmitter.send(OutboundGPGMessage.forSession(sessionId, new GPGMessage.JoinGame(
                            hostConnection.getPlayer().name(), hostConnection.getPlayer().id())));
                    gpgEmitter.send(OutboundGPGMessage.forSession(hostConnection.getSessionId(),
                                                                  new GPGMessage.ConnectToPeer(player.name(),
                                                                                               player.id(), true)));
                    playerConnections.values()
                                     .stream()
                                     .filter(playerConnection -> playerConnection != hostConnection)
                                     .filter(playerConnection -> playerConnection != this)
                                     .filter(PlayerConnection::isConnectedToPeers)
                                     .forEach(peerConnection -> {
                                         gpgEmitter.send(OutboundGPGMessage.forSession(getSessionId(),
                                                                                       (GPGMessage.Server) new GPGMessage.ConnectToPeer(
                                                                                               peerConnection.getPlayer()
                                                                                                             .name(),
                                                                                               peerConnection.getPlayer()
                                                                                                             .id(),
                                                                                               true)));
                                         GPGMessage.Server message = new GPGMessage.ConnectToPeer(getPlayer().name(),
                                                                                                  getPlayer().id(),
                                                                                                  false);
                                         gpgEmitter.send(
                                                 OutboundGPGMessage.forSession(peerConnection.getSessionId(), message));
                                     });
                    connectedToPeers = true;
                })).exceptionally(_ -> {
                    lobbyEmitter.send(OutboundGameMessage.forSession(sessionId, new GameMessage.GameJoinFailed(null,
                                                                                                               "host_left_game",
                                                                                                               getGameId())));
                    return null;
                });
            }
        }

        private void stopTimeout() {
            timeoutFuture.cancel(false);
        }

        private Future<?> scheduleTimeout() {
            return scheduledExecutorService.schedule(() -> withLock(() -> {
                if (!connectedToGame && state != State.ENDED) {
                    removePlayerConnection(this);
                }
            }), PLAYER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        }
    }
}
