package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameFinishStats;
import com.faforever.server.game.dto.GameLaunchStats;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.interceptor.cdi.MDCPopulated;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.LobbyMode;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.GameInfoWithFilter;
import com.faforever.server.player.PlayerGameFilter;
import com.faforever.server.player.PlayerRegistry;
import io.micrometer.core.annotation.Counted;
import io.micrometer.core.instrument.LongTaskTimer;
import jakarta.enterprise.context.Dependent;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.LongAdder;

@Slf4j
@Dependent
class GameHandler {

    private final PlayerGameStateRegistry playerGameStates;
    private final GameRegistry gameRegistry;
    private final PlayerRegistry playerRegistry;

    private final Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter;
    private final Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter;
    private final ExecutorService gpgMessageExecutor;

    private final ScheduledExecutorService scheduledExecutorService;

    private final GameHandlerRepository gameHandlerRepository;
    private final GameEventPublisher gameEventPublisher;
    private final GameMetrics gameMetrics;

    private final GameSettingsHandler gameSettingsHandler;
    private final GameResultsHandler gameResultsHandler = new GameResultsHandler();

    private final InstantSource instantSource;

    private final CompletableFuture<@Nullable Void> hostedFuture = new CompletableFuture<>();
    private final Map<Integer, PlayerDetails> playerDetailsMap = new ConcurrentHashMap<>();
    private final LongAdder desyncs = new LongAdder();

    private @Nullable Integer gameId;
    private @Nullable GameDetails details;
    private @Nullable GameLaunchStats launchStats;
    private @Nullable Instant hostedAt;
    private @Nullable Instant launchedAt;

    @Getter(AccessLevel.PACKAGE)
    private State state = State.INITIALIZING;
    private PlayerGameFilter playerGameFilter = PlayerGameFilter.VISIBLE_TO_NONE;
    private @Nullable ScheduledFuture<?> allDisconnectedFuture;
    private LongTaskTimer.@Nullable Sample gameTimerSample;

    GameHandler(PlayerGameStateRegistry playerGameStates, GameRegistry gameRegistry, PlayerRegistry playerRegistry,
                @Channel("lobby-outbound") Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter,
                @Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter,
                @GpgMessageExecutor
                ExecutorService gpgMessageExecutor,
                @SuppressWarnings("CdiInjectionPointsInspection") ScheduledExecutorService scheduledExecutorService,
                GameSettingsHandler gameSettingsHandler, GameHandlerRepository gameHandlerRepository,
                GameEventPublisher gameEventPublisher, GameMetrics gameMetrics, InstantSource instantSource) {
        this.playerGameStates = playerGameStates;
        this.gameRegistry = gameRegistry;
        this.playerRegistry = playerRegistry;
        this.gpgEmitter = gpgEmitter;
        this.lobbyEmitter = lobbyEmitter;
        this.gpgMessageExecutor = gpgMessageExecutor;
        this.scheduledExecutorService = scheduledExecutorService;
        this.gameSettingsHandler = gameSettingsHandler;
        this.gameHandlerRepository = gameHandlerRepository;
        this.gameEventPublisher = gameEventPublisher;
        this.gameMetrics = gameMetrics;
        this.instantSource = instantSource;
    }

    int getGameId() {
        if (gameId == null) {
            throw new IllegalStateException("Game id not set");
        }
        return gameId;
    }

    GameDetails getDetails() {
        if (details == null) {
            throw new IllegalStateException("Game details not set");
        }
        return details;
    }

    @Nullable GameInfoWithFilter createGameInfo() {
        if (details == null || gameId == null) {
            return null;
        }

        return GameListings.createGameInfo(gameId, details, state, gameSettingsHandler, this::getConnectedPlayer,
                                           hostedAt, launchedAt, playerGameFilter);
    }

    private @Nullable GamePlayer getConnectedPlayer(int playerId) {
        PlayerDetails playerDetails = playerDetailsMap.get(playerId);
        if (playerDetails == null || playerDetails.getState() != PlayerConnectionState.CONNECTED) {
            return null;
        }
        return playerDetails.getPlayer();
    }

    void initializeDetails(int gameId, String title, String mapName, GameDetails gameDetails) {
        if (details != null || this.gameId != null) {
            throw new IllegalStateException("Game details already set");
        }

        this.gameId = gameId;
        this.details = gameDetails;
        this.gameSettingsHandler.setTitle(title);
        this.gameSettingsHandler.setMapName(mapName);
        this.gameTimerSample = gameMetrics.startGameTimer(gameDetails);
    }

    @Counted(value = "faf.games.action", extraTags = {"type", "launch"})
    boolean launch(PlayerLaunchDetails playerLaunchDetails) {
        if (details == null || gameId == null) {
            LOG.warn("Game details not set");
            return false;
        }

        if (playerDetailsMap.containsKey(playerLaunchDetails.player().id())) {
            LOG.warn("Player is already part of game");
            return false;
        }

        LOG.debug("Sending launch response with details {}", playerLaunchDetails);

        GameType gameType = details.gameType();
        LobbyMode lobbyMode = gameType instanceof GameType.PlayerControlled ?
                              LobbyMode.DEFAULT_LOBBY :
                              LobbyMode.AUTO_LOBBY;
        GameMessage.GameLaunchResponse gameLaunchResponse = new GameMessage.GameLaunchResponse(gameId,
                                                                                               gameSettingsHandler.getGameTitle(),
                                                                                               details.featuredMod()
                                                                                                      .technicalName(),
                                                                                               lobbyMode, gameType,
                                                                                               details.leaderboard()
                                                                                                      .technicalName(),
                                                                                               gameSettingsHandler.getMapFolderName(),
                                                                                               playerLaunchDetails.mapPosition(),
                                                                                               playerLaunchDetails.expectedPlayers(),
                                                                                               playerLaunchDetails.gameOptions(),
                                                                                               playerLaunchDetails.team(),
                                                                                               playerLaunchDetails.faction());


        long sessionId = playerLaunchDetails.sessionId();
        GamePlayer player = playerLaunchDetails.player();
        playerDetailsMap.put(player.id(), new PlayerDetails(player, sessionId));

        try {
            lobbyEmitter.send(OutboundGameMessage.forSession(sessionId, gameLaunchResponse))
                        .toCompletableFuture()
                        .get(10, TimeUnit.SECONDS);
            return true;
        } catch (RuntimeException | InterruptedException | ExecutionException | TimeoutException e) {
            LOG.warn("Unable to send launch message", e);
            removePlayer(player.id());
            return false;
        }
    }

    boolean updatePlayerSession(int playerId, long sessionId) {
        PlayerDetails playerDetails = playerDetailsMap.get(playerId);
        if (playerDetails == null) {
            LOG.warn("Trying to update session for player that is not connected to the game");
            return false;
        }

        if (allDisconnectedFuture != null) {
            allDisconnectedFuture.cancel(false);
        }

        playerDetails.setSessionId(sessionId);
        if (playerDetails.getState() == PlayerConnectionState.DISCONNECTED) {
            playerDetails.setState(PlayerConnectionState.CONNECTED);
        }
        return true;
    }

    void markPlayerDisconnected(long sessionId, int playerId) {
        PlayerDetails playerDetails = playerDetailsMap.get(playerId);
        if (playerDetails == null) {
            LOG.warn("Disconnected player is not in any game");
            return;
        }

        if (playerDetails.getSessionId() != sessionId) {
            return;
        }

        if (playerDetails.getState() == PlayerConnectionState.ENDED) {
            removePlayer(playerId);
        } else {
            playerDetails.setState(PlayerConnectionState.DISCONNECTED);
        }
    }

    boolean isJoinable() {
        return state == State.LOBBY && details != null && details.gameType() instanceof GameType.PlayerControlled;
    }

    boolean passwordMatches(@Nullable String password) {
        return details != null && (details.password() == null || details.password().equals(password));
    }

    boolean isVisibleToPlayer(GamePlayer player) {
        return playerGameFilter.isVisible(player.id(),
                                          leaderboard -> gameHandlerRepository.loadPlayerRating(player.id(),
                                                                                                leaderboard.id()));
    }


    @MDCPopulated
    void accept(InboundGPGMessage<GPGMessage.Client> message) {
        try {
            gpgMessageExecutor.execute(() -> processGPGMessage(message));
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
            gameMetrics.timeGpgMessage(message.message().content().getClass(), () -> handleGPGMessage(message));
        } catch (RuntimeException e) {
            LOG.warn("Unable to process gpg message", e);
        } finally {
            MDC.remove(MDCInterceptor.SESSION_ID);
            MDC.remove(MDCInterceptor.PLAYER_ID);
            MDC.remove(MDCInterceptor.GAME_ID);
        }
    }

    private void handleGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        if (details == null || gameId == null) {
            throw new IllegalStateException("GPG message received before game details set");
        }

        LOG.debug("Received gpg message: {}", message.message().content());
        long sessionId = message.sessionId();
        int playerId = message.playerId();
        PlayerDetails player = playerDetailsMap.get(playerId);
        if (player == null) {
            throw new IllegalStateException("GPG message received for player not associated with game");
        }

        int hostId = details.host().id();
        boolean isHost = playerId == hostId;
        switch (message.message().content()) {
            case GPGMessage.Client.GameSetting gameSetting when isHost -> handleGameSetting(gameSetting);
            case GPGMessage.Client.GameSetting gameSetting ->
                    LOG.warn("Game setup message received from non host {}", gameSetting);
            case GPGMessage.EnforceRating _ -> {}
            case GPGMessage.Bottleneck bottleneck -> LOG.debug("Bottleneck detected: {}", bottleneck);
            case GPGMessage.BottleneckCleared _ -> LOG.debug("Bottleneck cleared");
            case GPGMessage.Desync _ -> desyncs.increment();
            case GPGMessage.Disconnected disconnected -> LOG.debug("Player disconnected: {}", disconnected);
            case GPGMessage.GameEnded _ -> {
                player.setState(PlayerConnectionState.ENDED);
                endIfFinished();
            }
            case GPGMessage.GameFull _ -> LOG.debug("Game is full");
            case GPGMessage.GameResult gameResult -> gameResultsHandler.handleGameResults(playerId, gameResult);
            case GPGMessage.GameState(GPGMessage.GameState.Value messageValue) -> {
                switch (messageValue) {
                    case GPGMessage.GameState.Value.Known.IDLE -> {}
                    case GPGMessage.GameState.Value.Known.LOBBY -> {
                        player.setState(PlayerConnectionState.CONNECTED);
                        if (isHost) {
                            hostGame(sessionId);
                        } else {
                            PlayerDetails hostDetails = playerDetailsMap.get(hostId);
                            if (hostDetails == null) {
                                lobbyEmitter.send(OutboundGameMessage.forSession(player.getSessionId(),
                                                                                 new GameMessage.GameJoinFailed(null,
                                                                                         "host_left_game", gameId)));
                            } else {
                                hostedFuture.thenRun(() -> joinGame(hostDetails, player));
                            }
                        }
                    }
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
                        removePlayer(playerId);
                    }
                    case GPGMessage.GameState.Value.Unknown(String unknownState) ->
                            LOG.warn("Unknown game state received {}", unknownState);
                }
            }
            case GPGMessage.IceMsg iceMsg -> handleIceMsg(iceMsg, playerId);
            case GPGMessage.JsonStats(JsonStatsPayload jsonStats) -> {
                //        try {
                //            game.reportArmyStats(stats);
                //        } catch (Exception e) {
                //            LOG.warnf("Failed to parse JSON stats: %s", e.getMessage());
                //        }
            }
            case GPGMessage.LaunchStatus launchStatus -> LOG.info("Launch status: {}", launchStatus.status());
            case GPGMessage.OperationComplete operationComplete -> handleOperationComplete(operationComplete);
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

    private void handleOperationComplete(GPGMessage.OperationComplete operationComplete) {
        boolean primary = operationComplete.primary();
        boolean secondary = operationComplete.secondary();
        String delta = operationComplete.time();

        LOG.info("Operation complete: primary={}, secondary={}, delta={}", primary, secondary, delta);
    }

    private void handleIceMsg(GPGMessage.IceMsg iceMsg, int playerId) {
        int receiverId = iceMsg.receiverId();
        String iceMessage = iceMsg.iceMessage();
        LOG.debug("ICE message for player {}: {}", receiverId, iceMessage);
        PlayerDetails playerDetails = playerDetailsMap.get(receiverId);
        if (playerDetails == null) {
            return;
        }
        gpgEmitter.send(OutboundGPGMessage.forSession(playerDetails.getSessionId(),
                                                      new GPGMessage.IceMsg(playerId, iceMessage)));
    }

    private void handleGameSetting(GPGMessage.Client.GameSetting gameSetting) {
        if (state != State.LOBBY) {
            LOG.warn("Game setup received not while not in lobby");
            return;
        }

        gameSettingsHandler.handleGameSetup(gameSetting);
        markDirty();
    }

    private void onLaunch() {
        if (gameId == null || details == null) {
            throw new IllegalStateException("Game id and/or details not set");
        }

        launchedAt = instantSource.instant();
        state = State.LIVE;
        playerGameFilter = PlayerGameFilter.VISIBLE_TO_ALL;

        launchStats = gameSettingsHandler.createGameStats();

        gameEventPublisher.gameLaunched(gameId, instantSource.instant(), launchStats, details);
        markDirty();
    }

    private void joinGame(PlayerDetails hostDetails, PlayerDetails playerDetails) {
        LOG.info("Joining game");

        gpgEmitter.send(OutboundGPGMessage.forSession(playerDetails.getSessionId(),
                                                      new GPGMessage.JoinGame(hostDetails.getPlayer().name(),
                                                                              hostDetails.getPlayer().id())));
        gpgEmitter.send(OutboundGPGMessage.forSession(hostDetails.getSessionId(),
                                                      new GPGMessage.ConnectToPeer(playerDetails.getPlayer().name(),
                                                                                   playerDetails.getPlayer().id(),
                                                                                   true)));
        playerDetailsMap.forEach((peerId, peerDetails) -> {
            if (peerId == hostDetails.getPlayer().id() ||
                peerId == playerDetails.getPlayer().id() ||
                peerDetails.getState() != PlayerConnectionState.CONNECTED) {
                return;
            }

            gpgEmitter.send(OutboundGPGMessage.forSession(playerDetails.getSessionId(),
                                                          new GPGMessage.ConnectToPeer(peerDetails.getPlayer().name(),
                                                                                       peerId, true)));
            gpgEmitter.send(OutboundGPGMessage.forSession(peerDetails.getSessionId(),
                                                          new GPGMessage.ConnectToPeer(playerDetails.getPlayer().name(),
                                                                                       playerDetails.getPlayer().id(),
                                                                                       false)));
        });
    }

    private void hostGame(long sessionId) {
        LOG.info("Hosting game");
        gpgEmitter.send(OutboundGPGMessage.forSession(sessionId,
                                                      new GPGMessage.HostGame(gameSettingsHandler.getMapFolderName())));
        hostedAt = instantSource.instant();
        state = State.LOBBY;
        playerGameFilter = details == null ?
                           PlayerGameFilter.VISIBLE_TO_NONE :
                           GameListings.createFilter(details, playerDetailsMap::containsKey);
        hostedFuture.complete(null);
        markDirty();
    }

    private void endIfFinished() {
        if (state == State.ENDED || playersStillConnected()) {
            return;
        }

        if (playerDetailsMap.values()
                            .stream()
                            .map(PlayerDetails::getState)
                            .anyMatch(PlayerConnectionState.DISCONNECTED::equals)) {
            allDisconnectedFuture = scheduledExecutorService.schedule(this::closeGame, 5, TimeUnit.MINUTES);
            return;
        }

        closeGame();
    }

    private void removePlayer(int playerId) {
        PlayerDetails removedPlayerDetails = playerDetailsMap.remove(playerId);
        if (removedPlayerDetails == null) {
            LOG.info("Player already removed");
            return;
        }

        if (gameId != null) {
            playerGameStates.removePlaying(playerId, gameId);
        }

        if (details != null && playerId == details.host().id()) {
            hostedFuture.cancel(false);
        }

        if (state == State.LOBBY && removedPlayerDetails.getState() != PlayerConnectionState.CONNECTING) {
            gameSettingsHandler.removePlayer(playerId);
            playerDetailsMap.values()
                            .stream()
                            .filter(playerDetails -> playerDetails.getState() == PlayerConnectionState.CONNECTED)
                            .forEach(playerDetails -> gpgEmitter.send(
                                    OutboundGPGMessage.forSession(playerDetails.getSessionId(),
                                                                  new GPGMessage.DisconnectFromPeer(playerId))));
        }
        markDirty();
        endIfFinished();
    }

    void closeGame() {
        if (state == State.ENDED) {
            LOG.info("Game already closed");
            return;
        }

        if (gameId != null) {
            switch (state) {
                case INITIALIZING -> {
                    LOG.info("Game cancelled pre initialization");
                    gameEventPublisher.gameCancelled(gameId);
                }
                case LOBBY -> {
                    LOG.info("Game cancelled pre launch");
                    gameEventPublisher.gameCancelled(gameId);
                }
                case LIVE -> onFinish();
            }
        } else {
            LOG.warn("Game closed without id");
        }

        if (details != null) {
            gameMetrics.recordGameEnd(details, state);
        } else {
            LOG.warn("Game closed without details");
        }

        state = State.ENDED;
        if (gameTimerSample != null) {
            gameTimerSample.stop();
        }

        Set.copyOf(playerDetailsMap.keySet()).forEach(this::removePlayer);
        gameRegistry.remove(this);
        List<Runnable> runnables = gpgMessageExecutor.shutdownNow();
        if (!runnables.isEmpty()) {
            LOG.warn("Game shutdown when gpg messages yet to be processed");
        }
        GameInfoWithFilter gameInfoWithFilter = createGameInfo();
        if (gameInfoWithFilter == null) {
            return;
        }

        playerRegistry.stageUpdate(gameInfoWithFilter);
    }

    private void onFinish() {
        if (launchStats == null || gameId == null || details == null) {
            LOG.warn("Game finished without launch stats");
            return;
        }

        LOG.info("Game finished normally");
        GameFinishStats finishStats = gameResultsHandler.computeFinishStats(launchStats, desyncs.sum());

        gameEventPublisher.gameFinished(gameId, instantSource.instant(), finishStats, details);
    }

    private boolean playersStillConnected() {
        if (details == null) {
            return false;
        }
        if (state == State.LOBBY) {
            PlayerDetails hostDetails = playerDetailsMap.get(details.host().id());
            return hostDetails != null && hostDetails.getState() != PlayerConnectionState.ENDED;
        } else {
            return !playerDetailsMap.values()
                                    .stream()
                                    .map(PlayerDetails::getState)
                                    .allMatch(state -> state == PlayerConnectionState.DISCONNECTED ||
                                                       state == PlayerConnectionState.ENDED);
        }
    }

    private void markDirty() {
        GameInfoWithFilter gameInfo = createGameInfo();
        if (gameInfo == null) {
            return;
        }

        playerRegistry.stageUpdate(gameInfo);
    }

    enum State {
        INITIALIZING, LOBBY, LIVE, ENDED
    }

    private enum PlayerConnectionState {
        CONNECTING, CONNECTED, ENDED, DISCONNECTED
    }

    @Setter
    @Getter
    private class PlayerDetails {
        private final GamePlayer player;

        private long sessionId;
        private PlayerConnectionState state = PlayerConnectionState.CONNECTING;
        private Future<?> timeoutFuture = createTimeoutFuture();

        private PlayerDetails(GamePlayer player, long sessionId) {
            this.player = player;
            this.sessionId = sessionId;
        }

        private void setState(PlayerConnectionState state) {
            if (state == this.state) {
                return;
            }

            this.state = state;
            markDirty();
            switch (state) {
                case CONNECTING, DISCONNECTED -> {
                    if (timeoutFuture.isDone()) {
                        timeoutFuture = createTimeoutFuture();
                    }
                }
                case ENDED, CONNECTED -> timeoutFuture.cancel(false);
            }
        }

        private Future<?> createTimeoutFuture() {
            return scheduledExecutorService.schedule(() -> {
                if (this.state == PlayerConnectionState.CONNECTING ||
                    this.state == PlayerConnectionState.DISCONNECTED) {
                    removePlayer(player.id());
                }
            }, 2, TimeUnit.MINUTES);
        }
    }
}
