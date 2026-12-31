package com.faforever.server.game.instance;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameHandlerState;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerConnectionStage;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.GameOutcomeStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.game.event.GameDesyncEvent;
import com.faforever.server.game.event.GameEvent;
import com.faforever.server.game.event.GameLifecycleEvent;
import com.faforever.server.game.event.GamePlayerEvent;
import com.faforever.server.game.event.GameSnapshotEvent;
import com.faforever.server.game.event.GameTeamkillEvent;
import com.faforever.server.game.event.GameUpdateEvent;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.interceptor.cdi.MDCInterceptor.MDCScope;
import com.faforever.server.interceptor.cdi.MDCPopulated;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.GameOption;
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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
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
import java.util.stream.Collectors;

@Slf4j
@Dependent
public class GameHandler {

    private static final Duration PLAYER_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration DISCONNECT_GRACE_PERIOD = Duration.ofMinutes(5);

    private final ScheduledExecutorService scheduledExecutorService;

    private final Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter;
    private final Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter;
    private final ExecutorService gpgMessageExecutor;
    private final Event<GameEvent> gameEvent;
    private final Event<GameSnapshotEvent> snapshotEvent;

    private final GameHandlerMetrics gameMetrics;

    private final GameSettings gameSettings;
    private final GameResults gameResults = new GameResults();
    private final PeerConnections peerConnections = new PeerConnections();

    private final InstantSource instantSource;
    private final int maxUnrecognizedSessionMessages;
    private final Duration serviceGameLaunchTimeout;
    private final Duration operationCompleteTimeout;
    private final Duration lobbyReconnectTimeout;

    private final Map<Integer, PlayerConnection> playerConnections = new ConcurrentHashMap<>();
    private final Set<GameTeamkillEvent> recordedTeamkills = new HashSet<>();
    private final Lock gameLock = new ReentrantLock();
    private Future<?> allDisconnectedFuture = CompletableFuture.completedFuture(null);
    private Future<?> launchTimeoutFuture = CompletableFuture.completedFuture(null);
    private Future<?> operationCompleteTimeoutFuture = CompletableFuture.completedFuture(null);

    @Getter
    private final int gameId;
    @Getter
    private final GameDetails details;
    private final LongTaskTimer.Sample gameTimerSample;

    private @Nullable Instant hostedAt;
    private @Nullable Instant launchedAt;
    @Getter
    private volatile GameHandlerState state = GameHandlerState.INITIALIZING;
    private volatile PlayerGameFilter playerGameFilter = PlayerGameFilter.VISIBLE_TO_NONE;
    @Getter(AccessLevel.PACKAGE)
    private volatile GameInfo gameInfo;

    GameHandler(GameSetup gameSetup,
                @Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter,
                @Channel("lobby-outbound") Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter,
                @GpgMessageExecutor ExecutorService gpgMessageExecutor, Event<GameEvent> gameEvent,
                Event<GameSnapshotEvent> snapshotEvent,
                @SuppressWarnings("CdiInjectionPointsInspection") ScheduledExecutorService scheduledExecutorService,
                GameSettings gameSettings, GameHandlerMetrics gameMetrics, InstantSource instantSource,
                @ConfigProperty(name = "faf.max-message-queue-size") int maxMessageQueueSize,
                @ConfigProperty(name = "faf.service-game.launch-timeout") Duration serviceGameLaunchTimeout,
                @ConfigProperty(name = "faf.coop.operation-complete-timeout") Duration operationCompleteTimeout,
                @ConfigProperty(name = "faf.lobby.reconnect-timeout") Duration lobbyReconnectTimeout) {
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
        this.serviceGameLaunchTimeout = serviceGameLaunchTimeout;
        this.operationCompleteTimeout = operationCompleteTimeout;
        this.lobbyReconnectTimeout = lobbyReconnectTimeout;
        this.gameId = gameSetup.gameId();
        this.details = gameSetup.details();
        this.gameTimerSample = gameMetrics.startGameTimer(details);
        this.gameInfo = createGameInfo();
        processAdditionalDetails(gameSetup.additionalDetails());
        scheduleLaunchTimeout();
    }

    private void processAdditionalDetails(GameSetup.AdditionalDetails additionalDetails) {
        switch (additionalDetails) {
            case GameSetup.AdditionalDetails.None _ -> {}
            case GameSetup.AdditionalDetails.Snapshot(GameSnapshot snapshot) -> restore(snapshot);
            case GameSetup.AdditionalDetails.GameOptions(List<GameOption<?>> gameOptions) ->
                    initializeGameOptions(gameOptions);
        }
    }

    /// Checks whether the player may join the game, in the order of the [JoinCheck] values. `ratingFunction` is only
    /// called when the game's visibility depends on the player's rating.
    public JoinCheck checkJoin(int playerId, @Nullable String password,
                               Function<Leaderboard, @Nullable LeaderboardRating> ratingFunction) {
        if (!isJoinable()) {
            return JoinCheck.NOT_JOINABLE;
        }
        if (!passwordMatches(password)) {
            return JoinCheck.WRONG_PASSWORD;
        }
        if (!isVisibleToPlayer(playerId, ratingFunction)) {
            return JoinCheck.NOT_ELIGIBLE;
        }
        return JoinCheck.JOINABLE;
    }

    public @Nullable GameInfo getGameInfoVisibleTo(int playerId,
                                                   Function<Leaderboard, @Nullable LeaderboardRating> ratingFunction) {
        return isVisibleToPlayer(playerId, ratingFunction) ? gameInfo : null;
    }

    boolean isJoinable() {
        return state == GameHandlerState.LOBBY && details.gameType() instanceof GameType.PlayerControlled;
    }

    boolean passwordMatches(@Nullable String password) {
        return details.password() == null || details.password().equals(password);
    }

    boolean isVisibleToPlayer(int playerId, Function<Leaderboard, @Nullable LeaderboardRating> ratingFunction) {
        return playerGameFilter.isVisible(playerId, ratingFunction);
    }

    @MDCPopulated
    public StartResult startPlayer(PlayerLaunchDetails playerLaunchDetails) {
        return withLock(() -> {
            GamePlayer player = playerLaunchDetails.player();
            if (state == GameHandlerState.LIVE || state == GameHandlerState.ENDED) {
                LOG.warn("Not starting player {} in game that is already {}", player.id(), state);
                return StartResult.REJECTED;
            }

            if (playerConnections.containsKey(player.id())) {
                LOG.warn("Player {} is already part of game", player.id());
                return StartResult.ALREADY_IN_GAME;
            }

            PlayerConnection playerConnection = new PlayerConnection(player, playerLaunchDetails.sessionId(),
                                                                     this::scheduleLobbyTimeout);
            playerConnections.put(player.id(), playerConnection);
            gameSettings.registerPlayer(player);

            LOG.debug("Sending launch response with details {}", playerLaunchDetails);
            try {
                lobbyEmitter.send(OutboundGameMessage.forSession(playerConnection.sessionId,
                                                                 launchResponse(playerLaunchDetails)));
                recordSnapshot();
                LOG.info("Started player {} with session {} in game", player.id(), playerConnection.sessionId);
                return StartResult.STARTED;
            } catch (RuntimeException e) {
                LOG.warn("Unable to send launch message to player {}", player.id(), e);
                removePlayerConnection(playerConnection, false);
                return StartResult.REJECTED;
            }
        });
    }

    public RestoreResult updatePlayerSession(int playerId, long sessionId) {
        return withLock(() -> {
            PlayerConnection playerConnection = playerConnections.get(playerId);
            if (playerConnection == null) {
                LOG.warn("Trying to update session for player {} that is not connected to the game", playerId);
                return RestoreResult.NOT_IN_GAME;
            }
            if (playerConnection.stage == PlayerConnectionStage.ENDED) {
                LOG.info("Not restoring the connection of player {} whose game has ended", playerId);
                return RestoreResult.ENDED;
            }
            LOG.info("Player {} restored their connection to the game with session {}, replacing session {}",
                     playerId, sessionId, playerConnection.sessionId);
            playerConnection.sessionId = sessionId;
            recordSnapshot();
            setActiveSession(playerConnection, true);
            replayUnrecognizedSessionMessages(playerConnection, sessionId);
            return RestoreResult.RESTORED;
        });
    }

    public void refreshPlayerSession(int playerId, long sessionId) {
        withLock(() -> {
            PlayerConnection playerConnection = connectionFor(playerId, sessionId);
            if (playerConnection != null && !playerConnection.activeSession) {
                LOG.info("Reconnected session {} of player {} to the game", sessionId, playerId);
                setActiveSession(playerConnection, true);
            }
        });
    }

    private void restore(GameSnapshot snapshot) {
        withLock(() -> {
            state = snapshot.state();
            hostedAt = snapshot.hostedAt();
            launchedAt = snapshot.launchedAt();
            gameSettings.restore(snapshot.settings());
            gameResults.restore(snapshot.results());
            peerConnections.restore(snapshot.peerConnections());
            snapshot.players().forEach(restoredPlayer -> {
                PlayerConnection playerConnection = new PlayerConnection(restoredPlayer.player(),
                                                                         restoredPlayer.sessionId(),
                                                                         this::scheduleLobbyTimeout);
                playerConnection.stage = restoredPlayer.stage();
                playerConnections.put(restoredPlayer.player().id(), playerConnection);
            });
            playerConnections.values().forEach(connection -> updateActiveSession(connection, false));
            playerGameFilter = switch (state) {
                case INITIALIZING -> PlayerGameFilter.VISIBLE_TO_NONE;
                case LOBBY -> GameListings.createFilter(details, playerConnections::containsKey);
                case LIVE, ENDED -> PlayerGameFilter.VISIBLE_TO_ALL;
            };
            LOG.info("Restored game {} in state {} with players {}", gameId, state, playerConnections.keySet());

            publishUpdate();
            checkAllGone();
        });
    }

    public boolean removePlayerSession(long sessionId, int playerId) {
        return withLock(() -> {
            PlayerConnection playerConnection = connectionFor(playerId, sessionId);
            if (playerConnection == null) {
                LOG.debug("Session {} of player {} is not connected to the game", sessionId, playerId);
                return false;
            }

            LOG.info("Session {} of player {} disconnected from the game", sessionId, playerId);

            // Ended players can't restore their session, so nothing would bring them back
            if (playerConnection.stage == PlayerConnectionStage.ENDED) {
                removePlayerConnection(playerConnection, false);
                return true;
            }

            setActiveSession(playerConnection, false);
            return true;
        });
    }

    /// @return whether the player is no longer part of the game
    public boolean releaseDisconnectedPlayer(int playerId) {
        return withLock(() -> {
            PlayerConnection playerConnection = playerConnections.get(playerId);
            if (playerConnection == null) {
                return true;
            }
            if (playerConnection.activeSession) {
                return false;
            }

            LOG.info("Player {} disconnected from the game and is starting another, removing them", playerId);
            removePlayerConnection(playerConnection, true);
            return true;
        });
    }

    public void accept(InboundGPGMessage<GPGMessage.Client> message) {
        try {
            gpgMessageExecutor.execute(() -> withLock(() -> processGPGMessage(message)));
        } catch (RejectedExecutionException e) {
            try (MDCScope _ = gameMdcScope()) {
                if (gpgMessageExecutor.isShutdown()) {
                    LOG.info("Dropping gpg message queued after game closed: {}", commandName(message));
                } else {
                    LOG.warn("Unable to queue gpg message due to full capacity: {}", commandName(message));
                    gameMetrics.gpgMessageDropped();
                }
            }
        }
    }

    public void closeGame() {
        closeGame(Set.of());
    }

    private void closeGame(Set<Integer> failedPlayerIds) {
        withLock(() -> {
            GameHandlerState stateAtEnd = state;
            if (stateAtEnd == GameHandlerState.ENDED) {
                LOG.debug("Game already closed");
                return;
            }
            state = GameHandlerState.ENDED;

            gameTimerSample.stop();
            gameMetrics.recordGameEnd(details, stateAtEnd);

            releaseAllPlayers();
            allDisconnectedFuture.cancel(false);
            launchTimeoutFuture.cancel(false);
            operationCompleteTimeoutFuture.cancel(false);

            // Everyone who was listed the game, whatever its filter was, needs to see it close
            playerGameFilter = PlayerGameFilter.VISIBLE_TO_ALL;
            publishUpdate();

            gpgMessageExecutor.shutdown();

            switch (stateAtEnd) {
                case INITIALIZING, LOBBY -> {
                    LOG.info("Game cancelled before launching, from {}, failed players {}", stateAtEnd,
                             failedPlayerIds);
                    gameEvent.fire(new GameLifecycleEvent.Cancelled(gameId, failedPlayerIds));
                }
                case LIVE -> {
                    Instant endedAt = instantSource.instant();
                    GameLaunchStats launchStats = gameSettings.computeLaunchStats();
                    Set<GamePlayerStats> gamePlayerStats = launchStats.playerStats();
                    GameValidity launchValidity = launchStats.validity();
                    // Only custom games can be too short
                    Duration duration = details.gameType() == GameType.PlayerControlled.CUSTOM && launchedAt != null ?
                                        Duration.between(launchedAt, endedAt) :
                                        null;
                    GameOutcomeStats outcomeStats = details.gameType() == GameType.PlayerControlled.COOP ?
                                                    gameResults.computeOutcomeStatsCoop(launchValidity,
                                                                                        gameSettings.getMapFolderName(),
                                                                                        gamePlayerStats.size()) :
                                                    gameResults.computeOutcomeStatsNonCoop(launchValidity,
                                                                                           gamePlayerStats, duration);
                    Map<Integer, GamePlayer> registeredPlayerMap = gameSettings.getRegisteredPlayerMap();
                    Map<GamePlayerStats, String> gamePlayerStatsArmyNameMap = new HashMap<>();
                    gamePlayerStats.forEach(gamePlayerStat -> {
                        switch (gamePlayerStat.slotHolder()) {
                            case SlotHolder.Player(int playerId) -> {
                                GamePlayer gamePlayer = registeredPlayerMap.get(playerId);
                                if (gamePlayer != null) {
                                    gamePlayerStatsArmyNameMap.put(gamePlayerStat, gamePlayer.name());
                                }
                            }
                            case SlotHolder.AI(String name) -> gamePlayerStatsArmyNameMap.put(gamePlayerStat, name);
                        }
                    });
                    Map<GamePlayerStats, JsonStatsPayload.ArmyStats> gamePlayerStatsArmyStatsMap = gameResults.computeArmyStats(
                            gamePlayerStatsArmyNameMap);
                    LOG.info("Game finished after {} with validity {}",
                             launchedAt == null ? "unknown time" : Duration.between(launchedAt, endedAt),
                             outcomeStats.validity());
                    gameEvent.fire(new GameLifecycleEvent.Finished(gameId, details, endedAt,
                                                                   new GameFinishStats(outcomeStats,
                                                                                       gamePlayerStatsArmyStatsMap)));
                }
            }
        });
    }

    private void processGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        String command = commandName(message);
        try (MDCScope _ = MDCScope.of(Map.of(MDCInterceptor.SESSION_ID, String.valueOf(message.sessionId()),
                                             MDCInterceptor.PLAYER_ID, String.valueOf(message.playerId()),
                                             MDCInterceptor.COMMAND, command))) {
            gameMetrics.timeGpgMessage(command, () -> handleGPGMessage(message));
        } catch (RuntimeException e) {
            LOG.warn("Unable to process gpg message {}", message.message().content(), e);
        }
    }

    private static String commandName(InboundGPGMessage<GPGMessage.Client> message) {
        return message.message().content().command();
    }

    private void handleGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        LOG.debug("Received gpg message: {}", message.message().content());
        if (state == GameHandlerState.ENDED) {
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
            case GPGMessage.EnforceRating _ -> {
                gameResults.enforceRating();
                recordSnapshot();
            }
            case GPGMessage.Bottleneck bottleneck -> LOG.debug("Bottleneck detected: {}", bottleneck);
            case GPGMessage.BottleneckCleared _ -> LOG.debug("Bottleneck cleared");
            case GPGMessage.Desync _ -> handleDesync(playerId);
            case GPGMessage.Disconnected disconnected -> LOG.debug("Player disconnected: {}", disconnected);
            case GPGMessage.GameEnded _ -> onPlayerEnded(playerConnection);
            case GPGMessage.GameFull _ -> LOG.debug("Game is full");
            case GPGMessage.GameResult gameResult -> {
                gameResults.handleGameResults(playerId, gameResult);
                recordSnapshot();
            }
            case GPGMessage.GameState(GPGMessage.GameState.Value value) -> handleGameState(playerConnection, value);
            case GPGMessage.IceMsg(int receiverId, String iceMessage) ->
                    forwardIceMessage(receiverId, iceMessage, playerId);
            //noinspection NullableProblems
            case GPGMessage.JsonStats(JsonStatsPayload(List<JsonStatsPayload.@Nullable ArmyStats> armyStats)) -> {
                gameResults.handleJsonStats(playerId, armyStats);
                recordSnapshot();
            }
            case GPGMessage.LaunchStatus launchStatus -> LOG.info("Launch status: {}", launchStatus.status());
            case GPGMessage.OperationComplete operationComplete -> {
                gameResults.handleOperationComplete(playerId, operationComplete);
                recordSnapshot();
                checkAllGone();
            }
            case GPGMessage.Rehost _ -> LOG.info("Game rehost requested");
            case GPGMessage.TeamkillHappened teamkillHappened -> handleTeamkill(teamkillHappened);
            case GPGMessage.TeamkillReport teamkillReport -> LOG.info("Teamkill reported: {}", teamkillReport);
            case GPGMessage.Chat _ -> {}
            case GPGMessage.Beat _ -> {}
            case GPGMessage.DisconnectedPeer disconnectedPeer -> {
                if (peerConnections.handleDisconnectedPeer(playerId, disconnectedPeer)) {
                    recordSnapshot();
                }
            }
            case GPGMessage.EstablishedPeer establishedPeer -> {
                if (peerConnections.handleEstablishedPeer(playerId, establishedPeer)) {
                    recordSnapshot();
                }
            }
            case GPGMessage.ProcessNatPacket _ -> {}
            case GPGMessage.XMLStats _ -> {}
            case GPGMessage.Unknown unknown -> {
                LOG.info("Received unknown GPG message: {}", unknown);
                gameMetrics.gpgMessageUnknown();
            }
            case GPGMessage.Invalid invalid -> {
                LOG.info("Received invalid GPG message: {}", invalid);
                gameMetrics.gpgMessageInvalid();
            }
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
                removePlayerConnection(playerConnection, true);
                recordSnapshot();
                checkAllGone();
            }
            case GPGMessage.GameState.Value.Unknown(String unknownState) ->
                    LOG.warn("Unknown game state received {}", unknownState);
        }
    }

    private void onPlayerLaunching(PlayerConnection playerConnection) {
        if (!isHost(playerConnection)) {
            LOG.debug("Non host launching");
            return;
        }

        if (state != GameHandlerState.LOBBY) {
            LOG.warn("Tried to launch game that is not in lobby state");
            return;
        }

        LOG.info("Launching game with players {}", playerConnections.keySet());
        launchedAt = instantSource.instant();
        state = GameHandlerState.LIVE;
        launchTimeoutFuture.cancel(false);
        playerGameFilter = PlayerGameFilter.VISIBLE_TO_ALL;
        publishUpdate();
        checkAllGone();

        gameEvent.fire(new GameLifecycleEvent.Launched(gameId, details, launchedAt, gameSettings.computeLaunchStats()));
    }

    /// Before launch there is no simulation to end, so the player's `GameEnded` never comes, and they leave the game
    /// straight away. After launch the player stays in the game until they send `GameState Ended`.
    private void onPlayerEnded(PlayerConnection playerConnection) {
        if (isBeforeLaunch()) {
            LOG.info("Player game ended before launch");
            removePlayerConnection(playerConnection, true);
            return;
        }

        if (playerConnection.stage == PlayerConnectionStage.ENDED) {
            LOG.debug("Player game already ended");
            return;
        }

        LOG.info("Player game ended at stage {}", playerConnection.stage);
        playerConnection.stage = PlayerConnectionStage.ENDED;
        playerConnection.stopLobbyTimeout();
        recordSnapshot();
        checkAllGone();
    }

    private void handleDesync(int playerId) {
        gameResults.recordDesync();
        Instant launchedAt = this.launchedAt;
        if (state == GameHandlerState.LIVE && launchedAt != null && gameResults.recordDesyncReporter(playerId)) {
            Instant reportedAt = instantSource.instant();
            int gameTime = Math.toIntExact(Duration.between(launchedAt, reportedAt).toSeconds());
            gameEvent.fire(new GameDesyncEvent(gameId, playerId, reportedAt, gameTime));
        }
        recordSnapshot();
    }

    /// Every player's game runs the sim and reports the same teamkill, so each is recorded once. Only teamkills between
    /// players of the game are recorded: AIs have the id 0, and the ids are not trusted beyond that.
    private void handleTeamkill(GPGMessage.TeamkillHappened teamkill) {
        LOG.debug("Teamkill happened: {}", teamkill);
        if (state != GameHandlerState.LIVE) {
            LOG.warn("Teamkill reported while game is not live: {}", teamkill);
            return;
        }

        int teamkillerId = teamkill.killerId();
        int victimId = teamkill.victimId();
        Map<Integer, GamePlayer> registeredPlayerMap = gameSettings.getRegisteredPlayerMap();
        if (!registeredPlayerMap.containsKey(teamkillerId) || !registeredPlayerMap.containsKey(victimId)) {
            LOG.debug("Ignoring teamkill not between players of the game: {}", teamkill);
            return;
        }

        GameTeamkillEvent teamkillEvent = new GameTeamkillEvent(gameId, teamkillerId, victimId, teamkill.time());
        if (recordedTeamkills.add(teamkillEvent)) {
            gameEvent.fire(teamkillEvent);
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
        if (state != GameHandlerState.LOBBY) {
            LOG.warn("Game setup received not while not in lobby");
            return;
        }

        gameSettings.processGameSetting(gameSetting);
        publishUpdate();
    }

    private void onPlayerReachedLobby(PlayerConnection playerConnection) {
        if (playerConnection.stage != PlayerConnectionStage.LAUNCHING) {
            LOG.warn("Player game reached the lobby again");
            return;
        }
        playerConnection.stage = PlayerConnectionStage.IN_LOBBY;
        playerConnection.stopLobbyTimeout();
        publishUpdate();

        if (isHost(playerConnection)) {
            LOG.info("Hosting game");
            sendGpg(playerConnection, new GPGMessage.HostGame(gameSettings.getMapFolderName()));
            playerConnection.stage = PlayerConnectionStage.JOINED;
            hostedAt = instantSource.instant();
            state = GameHandlerState.LOBBY;
            playerGameFilter = GameListings.createFilter(details, playerConnections::containsKey);
            publishUpdate();
            // Players who reached the lobby before the host were waiting for it to host
            playersWaitingForHost().forEach(this::joinPeers);
        } else if (state == GameHandlerState.INITIALIZING) {
            LOG.debug("Player waiting for host to host the game");
        } else {
            joinPeers(playerConnection);
        }
    }

    private void joinPeers(PlayerConnection joiner) {
        if (state != GameHandlerState.LOBBY) {
            LOG.error("Not joining player {} to game that is not in the lobby but {}", joiner.player.id(), state);
            sendJoinFailed(joiner, "game_not_ready");
            removePlayerConnection(joiner, false);
            return;
        }

        PlayerConnection host = Objects.requireNonNull(playerConnections.get(details.host().id()),
                                                       "A hosted game always has its host");
        LOG.info("Joining player {} to game", joiner.player.id());

        sendGpg(joiner, new GPGMessage.JoinGame(host.player.name(), host.player.id()));
        sendGpg(host, new GPGMessage.ConnectToPeer(joiner.player.name(), joiner.player.id(), true));
        playerConnections.values()
                         .stream()
                         .filter(peer -> peer != host && peer != joiner && peer.stage == PlayerConnectionStage.JOINED)
                         .forEach(peer -> {
                             sendGpg(joiner, new GPGMessage.ConnectToPeer(peer.player.name(), peer.player.id(), true));
                             sendGpg(peer,
                                     new GPGMessage.ConnectToPeer(joiner.player.name(), joiner.player.id(), false));
                         });
        joiner.stage = PlayerConnectionStage.JOINED;
        recordSnapshot();
    }

    private List<PlayerConnection> playersWaitingForHost() {
        return playerConnections.values()
                                .stream()
                                .filter(connection -> connection.stage == PlayerConnectionStage.IN_LOBBY)
                                .toList();
    }

    private void sendJoinFailed(PlayerConnection playerConnection, String reason) {
        lobbyEmitter.send(OutboundGameMessage.forSession(playerConnection.sessionId,
                                                         new GameMessage.GameJoinFailed(null, reason, gameId)));
    }

    private void removePlayerConnection(PlayerConnection playerConnection, boolean playerAbandoned) {
        playerConnection.cancelTimeouts();
        int playerId = playerConnection.player.id();
        if (!playerConnections.remove(playerId, playerConnection)) {
            LOG.warn("Tried removing connection of player {} that was no longer associated with the game", playerId);
            return;
        }
        LOG.info("Player {} left the game at stage {}{}", playerId, playerConnection.stage,
                 playerAbandoned ? ", abandoning it" : "");

        // Only joined players are connected to each other, so only they have a peer connection to drop
        if (playerConnection.stage == PlayerConnectionStage.JOINED) {
            playerConnections.values()
                             .stream()
                             .filter(peer -> peer.stage == PlayerConnectionStage.JOINED)
                             .forEach(peer -> sendGpg(peer, new GPGMessage.DisconnectFromPeer(playerId)));
        }
        peerConnections.removePlayer(playerId);
        gameEvent.fire(new GamePlayerEvent.Left(gameId, playerId));

        if (state == GameHandlerState.LOBBY) {
            gameSettings.removePlayer(playerId);
        }

        if (isServiceControlledBeforeLaunch()) {
            LOG.info("Cancelling service controlled game, player {} left before launch", playerId);
            closeGame(playerAbandoned ? Set.of(playerId) : Set.of());
            return;
        }
        publishUpdate();

        checkAllGone();
    }

    private void releaseAllPlayers() {
        playersWaitingForHost().forEach(waiting -> sendJoinFailed(waiting, "host_left_game"));
        Set<PlayerConnection> remainingConnections = Set.copyOf(playerConnections.values());
        playerConnections.clear();
        remainingConnections.forEach(playerConnection -> {
            playerConnection.cancelTimeouts();
            gameEvent.fire(new GamePlayerEvent.Left(gameId, playerConnection.player.id()));
        });
    }

    private void setActiveSession(PlayerConnection playerConnection, boolean activeSession) {
        updateActiveSession(playerConnection, activeSession);
        checkAllGone();
    }

    private void updateActiveSession(PlayerConnection playerConnection, boolean activeSession) {
        playerConnection.activeSession = activeSession;
        playerConnection.reconnectTimeoutFuture.cancel(false);
        if (!activeSession) {
            playerConnection.reconnectTimeoutFuture = scheduleReconnectTimeout(playerConnection);
        }
    }

    /// The host is covered by the disconnect grace period and service games by their launch timeout. A launched game
    /// keeps disconnected players, as their game may still be running.
    private Future<?> scheduleReconnectTimeout(PlayerConnection playerConnection) {
        if (isHost(playerConnection) || !isBeforeLaunch() ||
            !(details.gameType() instanceof GameType.PlayerControlled)) {
            return CompletableFuture.completedFuture(null);
        }

        return scheduledExecutorService.schedule(() -> withLock(() -> {
            if (isBeforeLaunch() && !playerConnection.activeSession &&
                playerConnections.get(playerConnection.player.id()) == playerConnection) {
                LOG.info("Player {} did not reconnect to the lobby within {}", playerConnection.player.id(),
                         lobbyReconnectTimeout);
                removePlayerConnection(playerConnection, true);
            }
        }), lobbyReconnectTimeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void checkAllGone() {
        if (state == GameHandlerState.ENDED) {
            return;
        }

        List<PlayerConnection> requiredConnections = requiredConnections();
        if (requiredConnections.isEmpty()) {
            if (isAwaitingOperationComplete()) {
                scheduleOperationCompleteTimeout();
            } else {
                closeGame();
            }
            return;
        }

        if (!noneHaveActiveSession(requiredConnections)) {
            allDisconnectedFuture.cancel(false);
            return;
        }

        if (allDisconnectedFuture.isDone()) {
            LOG.info("No required player is connected to the server, closing the game in {} unless one reconnects",
                     DISCONNECT_GRACE_PERIOD);
            allDisconnectedFuture = scheduledExecutorService.schedule(() -> withLock(() -> {
                if (state != GameHandlerState.ENDED && noneHaveActiveSession(requiredConnections())) {
                    LOG.info("Closing game, no required player reconnected within {}", DISCONNECT_GRACE_PERIOD);
                    closeGame(isServiceControlledBeforeLaunch() ? Set.of(details.host().id()) : Set.of());
                }
            }), DISCONNECT_GRACE_PERIOD.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    private boolean isBeforeLaunch() {
        return state == GameHandlerState.INITIALIZING || state == GameHandlerState.LOBBY;
    }

    /// The game only sends `OperationComplete` when the operation succeeded, so a failed one is only known to be over
    /// once the timeout has elapsed. Once no player is left in the game, none can send it.
    private boolean isAwaitingOperationComplete() {
        return details.gameType() == GameType.PlayerControlled.COOP && state == GameHandlerState.LIVE &&
               !gameResults.hasOperationResult() && !playerConnections.isEmpty();
    }

    private boolean isServiceControlledBeforeLaunch() {
        return details.gameType() instanceof GameType.ServiceControlled && isBeforeLaunch();
    }

    /// The players who keep the game open: the host before launch, and every player whose game hasn't ended after.
    private List<PlayerConnection> requiredConnections() {
        if (isBeforeLaunch()) {
            PlayerConnection hostConnection = playerConnections.get(details.host().id());
            return hostConnection == null ? List.of() : List.of(hostConnection);
        }
        return playerConnections.values()
                                .stream()
                                .filter(connection -> connection.stage != PlayerConnectionStage.ENDED)
                                .toList();
    }

    private static boolean noneHaveActiveSession(Collection<PlayerConnection> connections) {
        return connections.stream().noneMatch(connection -> connection.activeSession);
    }

    private Future<?> scheduleLobbyTimeout(PlayerConnection playerConnection) {
        return scheduledExecutorService.schedule(() -> withLock(() -> {
            if (playerConnection.stage == PlayerConnectionStage.LAUNCHING && state != GameHandlerState.ENDED) {
                LOG.info("Player {} did not reach the lobby within {}", playerConnection.player.id(), PLAYER_TIMEOUT);
                removePlayerConnection(playerConnection, true);
            }
        }), PLAYER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void scheduleLaunchTimeout() {
        if (!isServiceControlledBeforeLaunch()) {
            return;
        }

        launchTimeoutFuture = scheduledExecutorService.schedule(() -> withLock(() -> {
            if (!isServiceControlledBeforeLaunch()) {
                return;
            }

            Set<Integer> failedPlayerIds = notFullyConnectedPlayers();
            LOG.info("Cancelling service controlled game, it did not launch within {}, players not fully " +
                     "connected {}", serviceGameLaunchTimeout, failedPlayerIds);
            closeGame(failedPlayerIds);
        }), serviceGameLaunchTimeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    /// Once every player has ended, no player is left to keep the game open, so it closes when the timeout elapses
    /// unless an `OperationComplete` closes it first.
    private void scheduleOperationCompleteTimeout() {
        if (!operationCompleteTimeoutFuture.isDone()) {
            return;
        }

        LOG.info("All players ended, waiting up to {} for the operation result before finishing the game",
                 operationCompleteTimeout);
        operationCompleteTimeoutFuture = scheduledExecutorService.schedule(() -> withLock(() -> {
            if (state != GameHandlerState.ENDED) {
                LOG.info("No operation result reported within {}, finishing the game without one",
                         operationCompleteTimeout);
                closeGame();
            }
        }), operationCompleteTimeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private Set<Integer> notFullyConnectedPlayers() {
        Set<Integer> joinedPlayerIds = playerConnections.values()
                                                        .stream()
                                                        .filter(connection -> connection.stage ==
                                                                              PlayerConnectionStage.JOINED)
                                                        .map(connection -> connection.player.id())
                                                        .collect(Collectors.toSet());
        Set<Integer> failedPlayerIds = new HashSet<>(playerConnections.keySet());
        failedPlayerIds.removeAll(joinedPlayerIds);
        failedPlayerIds.addAll(peerConnections.notFullyConnected(joinedPlayerIds));
        return failedPlayerIds;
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
        return playerConnection != null && playerConnection.stage != PlayerConnectionStage.LAUNCHING ?
               playerConnection.player :
               null;
    }

    private void publishUpdate() {
        gameInfo = createGameInfo();
        gameEvent.fire(new GameUpdateEvent(gameInfo, playerGameFilter));
        recordSnapshot();
    }

    private void recordSnapshot() {
        if (state == GameHandlerState.ENDED) {
            return;
        }

        List<GameSnapshot.Player> players = playerConnections.values()
                                                             .stream()
                                                             .map(connection -> new GameSnapshot.Player(
                                                                     connection.player, connection.sessionId,
                                                                     connection.stage))
                                                             .toList();
        snapshotEvent.fire(new GameSnapshotEvent(
                new GameSnapshot(gameId, state, hostedAt, launchedAt, GameSnapshot.Details.of(details), players,
                                 gameSettings.snapshot(), gameResults.snapshot(), peerConnections.snapshot())));
    }

    private void withLock(Runnable action) {
        withLock(() -> {
            action.run();
            return null;
        });
    }

    /// Runs `supplier` with the game lock held and the game id in the MDC, so everything logged while the game's
    /// state is read or changed, including by the CDI observers of the events it fires, names the game.
    private <T extends @Nullable Object> T withLock(Supplier<T> supplier) {
        gameLock.lock();
        try (MDCScope _ = gameMdcScope()) {
            return supplier.get();
        } finally {
            gameLock.unlock();
        }
    }

    private MDCScope gameMdcScope() {
        return MDCScope.of(MDCInterceptor.GAME_ID, String.valueOf(gameId));
    }

    private void initializeGameOptions(List<? extends GameOption<?>> gameOptions) {
        withLock(() -> {
            gameOptions.forEach(gameSettings::processGameSetting);
            recordSnapshot();
        });
    }

    public enum StartResult {
        STARTED, ALREADY_IN_GAME, REJECTED
    }

    public enum JoinCheck {
        JOINABLE, NOT_JOINABLE, WRONG_PASSWORD, NOT_ELIGIBLE
    }

    public enum RestoreResult {
        RESTORED, NOT_IN_GAME, ENDED
    }

    private static final class PlayerConnection {
        private final GamePlayer player;
        private final Future<?> lobbyTimeoutFuture;
        private final List<InboundGPGMessage<GPGMessage.Client>> unrecognizedSessionMessages = new ArrayList<>();

        private long sessionId;
        private PlayerConnectionStage stage = PlayerConnectionStage.LAUNCHING;
        private boolean activeSession = true;
        private Future<?> reconnectTimeoutFuture = CompletableFuture.completedFuture(null);

        private PlayerConnection(GamePlayer player, long sessionId,
                                 Function<PlayerConnection, Future<?>> timeoutScheduler) {
            this.player = player;
            this.sessionId = sessionId;
            this.lobbyTimeoutFuture = timeoutScheduler.apply(this);
        }

        private void stopLobbyTimeout() {
            lobbyTimeoutFuture.cancel(false);
        }

        private void cancelTimeouts() {
            stopLobbyTimeout();
            reconnectTimeoutFuture.cancel(false);
        }
    }
}
