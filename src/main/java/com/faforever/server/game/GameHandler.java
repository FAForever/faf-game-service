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
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.GameInfoWithFilter;
import com.faforever.server.player.PlayerGameFilter;
import com.faforever.server.player.PlayerRegistry;
import io.micrometer.core.annotation.Counted;
import io.micrometer.core.instrument.LongTaskTimer;
import jakarta.enterprise.context.Dependent;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.LongAdder;

@Slf4j
@Dependent
class GameHandler {

    private final PlayerGameStateRegistry playerGameStateRegistry;
    private final GameRegistry gameRegistry;
    private final PlayerRegistry playerRegistry;

    private final Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter;
    private final ExecutorService gpgMessageExecutor;

    private final GameHandlerRepository gameHandlerRepository;
    private final GameEventPublisher gameEventPublisher;
    private final GameMetrics gameMetrics;

    private final GameSettingsHandler gameSettingsHandler;
    private final GameResultsHandler gameResultsHandler = new GameResultsHandler();

    private final InstantSource instantSource;

    private final GamePlayerConnectionRegistry gamePlayerConnectionRegistry;
    private final LongAdder desyncs = new LongAdder();

    private @Nullable Integer gameId;
    private @Nullable GameDetails details;
    private @Nullable GameLaunchStats launchStats;
    private @Nullable Instant hostedAt;
    private @Nullable Instant launchedAt;

    @Getter(AccessLevel.PACKAGE)
    private State state = State.INITIALIZING;
    private PlayerGameFilter playerGameFilter = PlayerGameFilter.VISIBLE_TO_NONE;
    private LongTaskTimer.@Nullable Sample gameTimerSample;

    GameHandler(PlayerGameStateRegistry playerGameStateRegistry, GameRegistry gameRegistry,
                PlayerRegistry playerRegistry,
                @Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter,
                PeerConnector peerConnector,
                @GpgMessageExecutor
                ExecutorService gpgMessageExecutor,
                @SuppressWarnings("CdiInjectionPointsInspection") ScheduledExecutorService scheduledExecutorService,
                GameSettingsHandler gameSettingsHandler, GameHandlerRepository gameHandlerRepository,
                GameEventPublisher gameEventPublisher, GameMetrics gameMetrics, InstantSource instantSource) {
        this.playerGameStateRegistry = playerGameStateRegistry;
        this.gameRegistry = gameRegistry;
        this.playerRegistry = playerRegistry;
        this.lobbyEmitter = lobbyEmitter;
        this.gpgMessageExecutor = gpgMessageExecutor;
        this.gameSettingsHandler = gameSettingsHandler;
        this.gameHandlerRepository = gameHandlerRepository;
        this.gameEventPublisher = gameEventPublisher;
        this.gameMetrics = gameMetrics;
        this.instantSource = instantSource;
        this.gamePlayerConnectionRegistry = new GamePlayerConnectionRegistry(peerConnector, scheduledExecutorService,
                                                                             this::stageUpdate, this::onPlayerGone,
                                                                             this::closeGame, this::onHosted,
                                                                             gameSettingsHandler::getMapFolderName);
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

        return GameListings.createGameInfo(gameId, details, state, gameSettingsHandler,
                                           gamePlayerConnectionRegistry::getConnectedPlayer,
                                           hostedAt, launchedAt, playerGameFilter);
    }

    void initializeDetails(int gameId, String title, String mapName, GameDetails gameDetails) {
        if (details != null || this.gameId != null) {
            throw new IllegalStateException("Game details already set");
        }

        this.gameId = gameId;
        this.details = gameDetails;
        this.gameSettingsHandler.setTitle(title);
        this.gameSettingsHandler.setMapName(mapName);
        this.gamePlayerConnectionRegistry.setHostId(details.host().id());
        this.gameTimerSample = gameMetrics.startGameTimer(gameDetails);
    }

    @Counted(value = "faf.games.action", extraTags = {"type", "launch"})
    boolean startPlayer(PlayerLaunchDetails playerLaunchDetails) {
        if (details == null || gameId == null) {
            LOG.warn("Game details not set");
            return false;
        }

        if (gamePlayerConnectionRegistry.contains(playerLaunchDetails.player().id())) {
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
        gamePlayerConnectionRegistry.add(player, sessionId);

        try {
            lobbyEmitter.send(OutboundGameMessage.forSession(sessionId, gameLaunchResponse));
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Unable to send launch message", e);
            gamePlayerConnectionRegistry.end(player.id(), sessionId);
            return false;
        }
    }

    boolean updatePlayerSession(int playerId, long sessionId) {
        return gamePlayerConnectionRegistry.newPlayerSession(playerId, sessionId);
    }

    void removePlayerSession(long sessionId, int playerId) {
        gamePlayerConnectionRegistry.disconnect(playerId, sessionId);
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
        if (details == null || gameId == null) {
            throw new IllegalStateException("GPG message received before game details set");
        }

        LOG.debug("Received gpg message: {}", message.message().content());
        long sessionId = message.sessionId();
        int playerId = message.playerId();
        if (!gamePlayerConnectionRegistry.contains(playerId)) {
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
            case GPGMessage.GameEnded _ -> gamePlayerConnectionRegistry.end(playerId, sessionId);
            case GPGMessage.GameFull _ -> LOG.debug("Game is full");
            case GPGMessage.GameResult gameResult -> gameResultsHandler.handleGameResults(playerId, gameResult);
            case GPGMessage.GameState(GPGMessage.GameState.Value messageValue) -> {
                switch (messageValue) {
                    case GPGMessage.GameState.Value.Known.IDLE -> {}
                    case GPGMessage.GameState.Value.Known.LOBBY ->
                            gamePlayerConnectionRegistry.connect(playerId, sessionId);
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
                        gamePlayerConnectionRegistry.end(playerId, sessionId);
                    }
                    case GPGMessage.GameState.Value.Unknown(String unknownState) ->
                            LOG.warn("Unknown game state received {}", unknownState);
                }
            }
            case GPGMessage.IceMsg iceMsg ->
                    gamePlayerConnectionRegistry.relayIce(playerId, iceMsg.receiverId(), iceMsg.iceMessage());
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

    private void handleGameSetting(GPGMessage.Client.GameSetting gameSetting) {
        if (state != State.LOBBY) {
            LOG.warn("Game setup received not while not in lobby");
            return;
        }

        gameSettingsHandler.handleGameSetup(gameSetting);
        stageUpdate();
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
        stageUpdate();
    }

    private void onHosted() {
        hostedAt = instantSource.instant();
        state = State.LOBBY;
        playerGameFilter = details == null ?
                           PlayerGameFilter.VISIBLE_TO_NONE :
                           GameListings.createFilter(details, gamePlayerConnectionRegistry::contains);
        stageUpdate();
    }

    private void onPlayerGone(int playerId) {
        if (gameId != null) {
            playerGameStateRegistry.removePlaying(playerId, gameId);
        }

        if (state == State.LOBBY) {
            gameSettingsHandler.removePlayer(playerId);
        }
        stageUpdate();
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

        gameRegistry.remove(this);
        gpgMessageExecutor.shutdown();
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

    private void stageUpdate() {
        GameInfoWithFilter gameInfo = createGameInfo();
        if (gameInfo == null) {
            return;
        }

        playerRegistry.stageUpdate(gameInfo);
    }

    enum State {
        INITIALIZING, LOBBY, LIVE, ENDED
    }
}
