package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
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
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
    private final Event<GameSnapshot> snapshotEvent;

    private final GameMetrics gameMetrics;

    private final GameSettings gameSettings;
    private final GameResults gameResults = new GameResults();

    private final InstantSource instantSource;
    private final int maxUnrecognizedSessionMessages;

    private final Map<Integer, PlayerConnection> playerConnections = new ConcurrentHashMap<>();
    private final Map<GamePlayerStats, String> gamePlayerStatsArmyNameMap = new ConcurrentHashMap<>();
    private final Lock gameLock = new ReentrantLock();
    private Future<?> allDisconnectedFuture = CompletableFuture.completedFuture(null);

    @Getter
    private final int gameId;
    @Getter
    private final GameDetails details;
    private final LongTaskTimer.Sample gameTimerSample;

    private @Nullable Instant hostedAt;
    private @Nullable Instant launchedAt;
    @Getter
    private volatile State state = State.INITIALIZING;
    private volatile PlayerGameFilter playerGameFilter = PlayerGameFilter.VISIBLE_TO_NONE;
    private volatile GameInfo gameInfo;

    GameHandler(GameSetup gameSetup,
                @Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter,
                @Channel("lobby-outbound") Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter,
                @GpgMessageExecutor ExecutorService gpgMessageExecutor, Event<GameEvent> gameEvent,
                Event<GameSnapshot> snapshotEvent,
                @SuppressWarnings("CdiInjectionPointsInspection") ScheduledExecutorService scheduledExecutorService,
                GameSettings gameSettings, GameMetrics gameMetrics, InstantSource instantSource,
                @ConfigProperty(name = "faf.max-message-queue-size") int maxMessageQueueSize) {
        this.lobbyEmitter = lobbyEmitter;
        this.gpgEmitter = gpgEmitter;
        this.gpgMessageExecutor = gpgMessageExecutor;
        this.gameEvent = gameEvent;
        this.snapshotEvent = snapshotEvent;
        this.gameSettings = gameSettings;
        this.gameMetrics = gameMetrics;
        this.instantSource = instantSource;
        this.scheduledExecutorService = scheduledExecutorService;
        this.maxUnrecognizedSessionMessages = maxMessageQueueSize == 0 ? Integer.MAX_VALUE : maxMessageQueueSize;
        this.gameId = gameSetup.gameId();
        this.details = gameSetup.details();
        this.gameTimerSample = gameMetrics.startGameTimer(details);
        this.gameInfo = createGameInfo();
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
        return gameInfo;
    }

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

            PlayerConnection playerConnection = new PlayerConnection(player, playerLaunchDetails.sessionId(),
                                                                     this::scheduleTimeout);
            playerConnections.put(player.id(), playerConnection);

            LOG.debug("Sending launch response with details {}", playerLaunchDetails);
            try {
                lobbyEmitter.send(OutboundGameMessage.forSession(playerConnection.sessionId,
                                                                 launchResponse(playerLaunchDetails)));
                recordSnapshot();
                return StartResult.STARTED;
            } catch (RuntimeException e) {
                LOG.warn("Unable to send launch message", e);
                removePlayerConnection(playerConnection);
                return StartResult.REJECTED;
            }
        });
    }

    boolean updatePlayerSession(int playerId, long sessionId) {
        return withLock(() -> {
            PlayerConnection playerConnection = playerConnections.get(playerId);
            if (playerConnection == null) {
                LOG.warn("Trying to update session for player that is not connected to the game");
                return false;
            }
            playerConnection.sessionId = sessionId;
            recordSnapshot();
            setConnectedToServer(playerConnection, true);
            replayUnrecognizedSessionMessages(playerConnection, sessionId);
            return true;
        });
    }

    void refreshPlayerSession(int playerId, long sessionId) {
        withLock(() -> {
            PlayerConnection playerConnection = connectionFor(playerId, sessionId);
            if (playerConnection != null && !playerConnection.connectedToServer) {
                LOG.info("Refreshed session {} for player {} to the game", playerId, sessionId);
                setConnectedToServer(playerConnection, true);
            }
        });
    }

    void restore(GameSnapshot snapshot) {
        withLock(() -> {
            state = snapshot.state();
            hostedAt = snapshot.hostedAt();
            launchedAt = snapshot.launchedAt();
            gameSettings.restore(snapshot.settings());
            gameResults.restore(snapshot.results());
            snapshot.players().forEach(restoredPlayer -> {
                PlayerConnection playerConnection = new PlayerConnection(restoredPlayer.player(),
                                                                         restoredPlayer.sessionId(),
                                                                         this::scheduleTimeout);
                playerConnection.stage = restoredPlayer.stage();
                playerConnection.connectedToServer = false;
                playerConnections.put(restoredPlayer.player().id(), playerConnection);
            });
            gamePlayerStatsArmyNameMap.clear();
            snapshot.launchedArmies().forEach(launchedArmy -> {
                GamePlayerStats gamePlayerStats = launchedArmy.toGamePlayerStats();
                if (gamePlayerStats == null) {
                    LOG.warn("Ignoring launched army without a player or AI: {}", launchedArmy);
                    return;
                }
                gamePlayerStatsArmyNameMap.put(gamePlayerStats, launchedArmy.name());
            });
            playerGameFilter = switch (state) {
                case INITIALIZING, ENDED -> PlayerGameFilter.VISIBLE_TO_NONE;
                case LOBBY -> GameListings.createFilter(details, playerConnections::containsKey);
                case LIVE -> PlayerGameFilter.VISIBLE_TO_ALL;
            };
            LOG.info("Restored game {} in state {} with players {}", gameId, state, playerConnections.keySet());

            publishUpdate();
            checkAllGone();
        });
    }

    boolean removePlayerSession(long sessionId, int playerId) {
        return withLock(() -> {
            PlayerConnection playerConnection = connectionFor(playerId, sessionId);
            if (playerConnection == null) {
                LOG.debug("Trying to disconnect session for player session that is not connected to the game");
                return false;
            }

            setConnectedToServer(playerConnection, false);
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
                case INITIALIZING, LOBBY -> {
                    LOG.info("Game cancelled before launching, from {}", stateAtEnd);
                    gameEvent.fire(new GameLifecycleEvent.Cancelled(gameId));
                }
                case LIVE -> {
                    LOG.info("Game finished normally");
                    GameLaunchStats launchStats = gameSettings.computeLaunchStats();
                    Set<GamePlayerStats> gamePlayerStats = launchStats.playerStats();
                    GameValidity launchValidity = launchStats.validity();
                    GameOutcomeStats outcomeStats = details.gameType() == GameType.PlayerControlled.COOP ?
                                                    gameResults.computeOutcomeStatsCoop(launchValidity,
                                                                                        gameSettings.getMapFolderName(),
                                                                                        gamePlayerStats.size()) :
                                                    gameResults.computeOutcomeStatsNonCoop(launchValidity,
                                                                                           gamePlayerStats);
                    Map<GamePlayerStats, JsonStatsPayload.ArmyStats> gamePlayerStatsArmyStatsMap = gameResults.computeArmyStats(
                            gamePlayerStatsArmyNameMap);
                    gameEvent.fire(new GameLifecycleEvent.Finished(gameId, details, instantSource.instant(),
                                                                   new GameFinishStats(outcomeStats,
                                                                                       gamePlayerStatsArmyStatsMap)));
                }
            }
        });
    }

    private void processGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        try (var _ = MDC.putCloseable(MDCInterceptor.SESSION_ID,
                                      String.valueOf(message.sessionId())); var _ = MDC.putCloseable(
                MDCInterceptor.PLAYER_ID, String.valueOf(message.playerId())); var _ = MDC.putCloseable(
                MDCInterceptor.GAME_ID, String.valueOf(gameId))) {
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
        PlayerConnection playerConnection = playerConnections.get(playerId);
        if (playerConnection == null) {
            throw new IllegalStateException("GPG message received for player not associated with game");
        }

        if (playerConnection.sessionId != message.sessionId()) {
            bufferUnrecognizedSessionMessage(playerConnection, message);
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
            case GPGMessage.Desync _ -> {
                gameResults.recordDesync();
                recordSnapshot();
            }
            case GPGMessage.Disconnected disconnected -> LOG.debug("Player disconnected: {}", disconnected);
            case GPGMessage.GameEnded _ -> removePlayerConnection(playerConnection);
            case GPGMessage.GameFull _ -> LOG.debug("Game is full");
            case GPGMessage.GameResult gameResult -> {
                gameResults.handleGameResults(playerId, gameResult);
                recordSnapshot();
            }
            case GPGMessage.GameState(GPGMessage.GameState.Value value) -> handleGameState(playerConnection, value);
            case GPGMessage.IceMsg(int receiverId, String iceMessage) ->
                    forwardIceMessage(receiverId, iceMessage, playerId);
            case GPGMessage.JsonStats(JsonStatsPayload(List<JsonStatsPayload.@Nullable ArmyStats> armyStats)) -> {
                gameResults.handleJsonStats(playerId, armyStats);
                recordSnapshot();
            }
            case GPGMessage.LaunchStatus launchStatus -> LOG.info("Launch status: {}", launchStatus.status());
            case GPGMessage.OperationComplete operationComplete -> {
                gameResults.handleOperationComplete(playerId, operationComplete);
                recordSnapshot();
            }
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

    private void bufferUnrecognizedSessionMessage(PlayerConnection playerConnection,
                                                  InboundGPGMessage<GPGMessage.Client> message) {
        if (playerConnection.unrecognizedSessionMessages.size() >= maxUnrecognizedSessionMessages) {
            LOG.warn("Dropping gpg message from unrecognized player session, buffer is full");
            return;
        }
        LOG.debug("Buffering gpg message from unrecognized player session until the player restores it");
        playerConnection.unrecognizedSessionMessages.add(message);
    }

    private void replayUnrecognizedSessionMessages(PlayerConnection playerConnection, long sessionId) {
        List<InboundGPGMessage<GPGMessage.Client>> buffered = List.copyOf(playerConnection.unrecognizedSessionMessages);
        playerConnection.unrecognizedSessionMessages.clear();
        buffered.stream().filter(message -> message.sessionId() == sessionId).forEach(this::processGPGMessage);
    }

    private void handleGameState(PlayerConnection playerConnection, GPGMessage.GameState.Value value) {
        switch (value) {
            case GPGMessage.GameState.Value.Known.IDLE -> {}
            case GPGMessage.GameState.Value.Known.LOBBY -> onPlayerReachedLobby(playerConnection);
            case GPGMessage.GameState.Value.Known.LAUNCHING -> onPlayerLaunching(playerConnection);
            case GPGMessage.GameState.Value.Known.ENDED -> {
                LOG.info("Player game closed");
                removePlayerConnection(playerConnection);
            }
            case GPGMessage.GameState.Value.Unknown(String unknownState) ->
                    LOG.warn("Unknown game state received {}", unknownState);
        }
    }

    /// Only the host's game launching launches the game; the other players' games follow it.
    private void onPlayerLaunching(PlayerConnection playerConnection) {
        if (!isHost(playerConnection)) {
            LOG.debug("Non host launching");
            return;
        }

        if (state != State.LOBBY) {
            LOG.warn("Tried to launch game that is not in lobby state");
            return;
        }

        LOG.info("Launching game");
        launchedAt = instantSource.instant();
        state = State.LIVE;
        playerGameFilter = PlayerGameFilter.VISIBLE_TO_ALL;
        GameLaunchStats launchStats = gameSettings.computeLaunchStats();
        // Before the update, which records the snapshot the army names are restored from
        recordArmyNames(launchStats);
        publishUpdate();
        // The rule for closing on disconnects changes from the host to every player
        checkAllGone();

        gameEvent.fire(new GameLifecycleEvent.Launched(gameId, details, launchedAt, launchStats));
    }

    private void recordArmyNames(GameLaunchStats launchStats) {
        gamePlayerStatsArmyNameMap.clear();
        launchStats.playerStats().forEach(gamePlayerStats -> {
            switch (gamePlayerStats.slotHolder()) {
                case SlotHolder.AI ai -> gamePlayerStatsArmyNameMap.put(gamePlayerStats, ai.name());
                case SlotHolder.Player player -> {
                    PlayerConnection playerStatsConnection = playerConnections.get(player.playerId());
                    if (playerStatsConnection == null) {
                        return;
                    }
                    gamePlayerStatsArmyNameMap.put(gamePlayerStats, playerStatsConnection.player.name());
                }
            }
        });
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
        if (playerConnection.stage != Stage.LAUNCHING) {
            LOG.warn("Player game reached the lobby again");
            return;
        }
        playerConnection.stage = Stage.IN_LOBBY;
        playerConnection.stopTimeout();
        publishUpdate();

        if (isHost(playerConnection)) {
            LOG.info("Hosting game");
            sendGpg(playerConnection, new GPGMessage.HostGame(gameSettings.getMapFolderName()));
            playerConnection.stage = Stage.JOINED;
            hostedAt = instantSource.instant();
            state = State.LOBBY;
            playerGameFilter = GameListings.createFilter(details, playerConnections::containsKey);
            publishUpdate();
            // Players who reached the lobby before the host were waiting for it to host
            playersWaitingForHost().forEach(this::joinPeers);
        } else if (state == State.INITIALIZING) {
            LOG.debug("Player waiting for host to host the game");
        } else {
            joinPeers(playerConnection);
        }
    }

    private void joinPeers(PlayerConnection joiner) {
        if (state != State.LOBBY) {
            LOG.error("Not joining player {} to game that is not in the lobby but {}", joiner.player.id(), state);
            sendJoinFailed(joiner, "game_not_ready");
            removePlayerConnection(joiner);
            return;
        }

        PlayerConnection host = Objects.requireNonNull(playerConnections.get(details.host().id()),
                                                       "A hosted game always has its host");
        LOG.info("Joining player {} to game", joiner.player.id());

        sendGpg(joiner, new GPGMessage.JoinGame(host.player.name(), host.player.id()));
        sendGpg(host, new GPGMessage.ConnectToPeer(joiner.player.name(), joiner.player.id(), true));
        playerConnections.values()
                         .stream()
                         .filter(peer -> peer != host && peer != joiner && peer.stage == Stage.JOINED)
                         .forEach(peer -> {
                             sendGpg(joiner, new GPGMessage.ConnectToPeer(peer.player.name(), peer.player.id(), true));
                             sendGpg(peer,
                                     new GPGMessage.ConnectToPeer(joiner.player.name(), joiner.player.id(), false));
                         });
        joiner.stage = Stage.JOINED;
        recordSnapshot();
    }

    private List<PlayerConnection> playersWaitingForHost() {
        return playerConnections.values().stream().filter(connection -> connection.stage == Stage.IN_LOBBY).toList();
    }

    private void sendJoinFailed(PlayerConnection playerConnection, String reason) {
        lobbyEmitter.send(OutboundGameMessage.forSession(playerConnection.sessionId,
                                                         new GameMessage.GameJoinFailed(null, reason, gameId)));
    }

    private void removePlayerConnection(PlayerConnection playerConnection) {
        playerConnection.stopTimeout();
        int playerId = playerConnection.player.id();
        if (!playerConnections.remove(playerId, playerConnection)) {
            LOG.warn("Tried removing player connection that was no longer associated with player id");
            return;
        }

        // Only joined players are connected to each other, so only they have a peer connection to drop
        if (playerConnection.stage == Stage.JOINED) {
            playerConnections.values()
                             .stream()
                             .filter(peer -> peer.stage == Stage.JOINED)
                             .forEach(peer -> sendGpg(peer, new GPGMessage.DisconnectFromPeer(playerId)));
        }
        gameEvent.fire(new GamePlayerEvent.Left(gameId, playerId));

        if (state == State.LOBBY) {
            gameSettings.removePlayer(playerId);
        }
        publishUpdate();

        checkAllGone();
    }

    private void releaseAllPlayers() {
        playersWaitingForHost().forEach(waiting -> sendJoinFailed(waiting, "host_left_game"));
        Set<PlayerConnection> remainingConnections = Set.copyOf(playerConnections.values());
        playerConnections.clear();
        remainingConnections.forEach(playerConnection -> {
            playerConnection.stopTimeout();
            gameEvent.fire(new GamePlayerEvent.Left(gameId, playerConnection.player.id()));
        });
    }

    private void setConnectedToServer(PlayerConnection playerConnection, boolean connectedToServer) {
        playerConnection.connectedToServer = connectedToServer;
        checkAllGone();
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

    /// The players the game cannot go on without: the host until the game launches, or every player once it has.
    private List<PlayerConnection> requiredConnections() {
        if (state == State.INITIALIZING || state == State.LOBBY) {
            return Stream.ofNullable(playerConnections.get(details.host().id())).toList();
        }
        return List.copyOf(playerConnections.values());
    }

    private static boolean noneConnectedToServer(Collection<PlayerConnection> connections) {
        return connections.stream().noneMatch(connection -> connection.connectedToServer);
    }

    private Future<?> scheduleTimeout(PlayerConnection playerConnection) {
        return scheduledExecutorService.schedule(() -> withLock(() -> {
            if (playerConnection.stage == Stage.LAUNCHING && state != State.ENDED) {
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
        return GameListings.createGameInfo(gameId, details, state, gameSettings, this::connectedPlayer, hostedAt,
                                           launchedAt);
    }

    private @Nullable GamePlayer connectedPlayer(int playerId) {
        PlayerConnection playerConnection = playerConnections.get(playerId);
        return playerConnection != null && playerConnection.stage != Stage.LAUNCHING ? playerConnection.player : null;
    }

    private void publishUpdate() {
        gameInfo = createGameInfo();
        gameEvent.fire(new GameUpdateEvent(gameInfo, playerGameFilter));
        recordSnapshot();
    }

    private void recordSnapshot() {
        if (state == State.ENDED) {
            return;
        }

        List<GameSnapshot.Player> players = playerConnections.values()
                                                             .stream()
                                                             .map(connection -> new GameSnapshot.Player(
                                                                     connection.player, connection.sessionId,
                                                                     connection.stage))
                                                             .toList();
        snapshotEvent.fire(
                new GameSnapshot(gameId, state, hostedAt, launchedAt, GameSnapshot.Details.of(details), players,
                                 launchedArmies(), gameSettings.snapshot(), gameResults.snapshot()));
    }

    private List<GameSnapshot.LaunchedArmy> launchedArmies() {
        return gamePlayerStatsArmyNameMap.entrySet()
                                         .stream()
                                         .map(entry -> GameSnapshot.LaunchedArmy.of(entry.getKey(), entry.getValue()))
                                         .sorted(Comparator.comparingInt(GameSnapshot.LaunchedArmy::army))
                                         .toList();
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
        STARTED, ALREADY_IN_GAME, REJECTED
    }

    enum State {
        INITIALIZING, LOBBY, LIVE, ENDED
    }

    enum Stage {
        LAUNCHING, IN_LOBBY, JOINED
    }

    /// Only read and changed with the game lock held.
    private static final class PlayerConnection {
        private final GamePlayer player;
        private final Future<?> timeoutFuture;
        /// GPG messages from sessions other than [#sessionId], in the order they were received.
        private final List<InboundGPGMessage<GPGMessage.Client>> unrecognizedSessionMessages = new ArrayList<>();

        private long sessionId;
        private Stage stage = Stage.LAUNCHING;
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
