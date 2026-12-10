package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GameLaunchStats;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.PlayerLaunchDetails;
import com.faforever.server.game.dto.RatingRange;
import com.faforever.server.game.dto.TeamResult;
import com.faforever.server.game.dto.Visibility;
import com.faforever.server.interceptor.cdi.MDCInterceptor;
import com.faforever.server.interceptor.cdi.MDCPopulated;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameMessage;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.faforever.server.message.client.dto.LobbyMode;
import com.faforever.server.message.service.GameLaunchResult;
import com.faforever.server.message.service.GameResultsCreate;
import com.faforever.server.message.service.InboundGPGMessage;
import com.faforever.server.message.service.OutboundGPGMessage;
import com.faforever.server.message.service.OutboundGameMessage;
import com.faforever.server.player.GameInfoWithFilter;
import com.faforever.server.player.PlayerGameFilter;
import com.faforever.server.player.PlayerTracker;
import com.faforever.server.player.dto.LeaderboardRating;
import io.micrometer.core.annotation.Counted;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.enterprise.context.Dependent;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;

@Slf4j
@Dependent
class GameHandler {

    private final GameTracker gameTracker;
    private final PlayerTracker playerTracker;

    private final Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter;
    private final Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter;
    private final Emitter<GameResultsCreate> gameResultsCreateEmitter;
    private final Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter;
    private final Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter;
    private final ThreadPoolExecutor gpgMessageExecutor;

    private final ScheduledExecutorService scheduledExecutorService;

    private final GameHandlerRepository gameHandlerRepository;

    private final GameSettingsHandler gameSettingsHandler;
    private final GameResultsHandler gameResultsHandler = new GameResultsHandler();

    private final InstantSource instantSource;

    private final Counter gpgDroppedMessageCounter;
    private final Meter.MeterProvider<Timer> gpgMessageProcessTimerProvider;
    private final Meter.MeterProvider<LongTaskTimer> gameTimerProvider;
    private final Meter.MeterProvider<Counter> gameEndStateCounterProvider;

    private final CompletableFuture<@Nullable Void> hostedFuture = new CompletableFuture<>();
    private final Map<Integer, PlayerDetails> playerDetailsMap = new ConcurrentHashMap<>();
    private final LongAdder desyncs = new LongAdder();
    private final long threadPrefix = new SplittableRandom().nextLong();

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

    GameHandler(GameTracker gameTracker, PlayerTracker playerTracker, MeterRegistry meterRegistry,
                @Channel("lobby-outbound") Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter,
                @Channel("lobby-outbound") Emitter<OutboundGameMessage<GameMessage.Server>> lobbyEmitter,
                @Channel("game-results-create") Emitter<GameResultsCreate> gameResultsCreateEmitter,
                @Channel("game-launch-create") Emitter<GameLaunchResult.Success> gameLaunchCreateEmitter,
                @Channel("game-launch-fail") Emitter<GameLaunchResult.Failure> gameLaunchFailEmitter,
                @ConfigProperty(name = "faf.max-message-queue-size", defaultValue = "0") int maxMessageQueueSize,
                @SuppressWarnings("CdiInjectionPointsInspection") ScheduledExecutorService scheduledExecutorService,
                GameSettingsHandler gameSettingsHandler, GameHandlerRepository gameHandlerRepository,
                InstantSource instantSource) {
        this.gameTracker = gameTracker;
        this.playerTracker = playerTracker;
        this.gpgEmitter = gpgEmitter;
        this.lobbyEmitter = lobbyEmitter;
        this.gameResultsCreateEmitter = gameResultsCreateEmitter;
        this.gameLaunchCreateEmitter = gameLaunchCreateEmitter;
        this.gameLaunchFailEmitter = gameLaunchFailEmitter;
        this.gpgMessageExecutor = createMessageExecutor(
                maxMessageQueueSize == 0 ? Integer.MAX_VALUE : maxMessageQueueSize);
        this.scheduledExecutorService = scheduledExecutorService;
        this.gameSettingsHandler = gameSettingsHandler;
        this.gameHandlerRepository = gameHandlerRepository;
        this.instantSource = instantSource;
        this.gpgDroppedMessageCounter = meterRegistry.counter("faf.gpg.messages.dropped");
        this.gpgMessageProcessTimerProvider = Timer.builder("faf.send")
                                                   .tag("direction", "inbound")
                                                   .publishPercentileHistogram()
                                                   .withRegistry(meterRegistry);
        this.gameTimerProvider = LongTaskTimer.builder("faf.game.duration")
                                              .minimumExpectedValue(Duration.ofMinutes(1))
                                              .maximumExpectedValue(Duration.ofHours(2))
                                              .publishPercentileHistogram()
                                              .withRegistry(meterRegistry);
        this.gameEndStateCounterProvider = Counter.builder("faf.game.end").withRegistry(meterRegistry);
    }

    private ThreadPoolExecutor createMessageExecutor(int queueSize) {
        ThreadFactory threadFactory = Thread.ofVirtual()
                                            .name("gpg-" + threadPrefix + "-", 0)
                                            .uncaughtExceptionHandler((_, _) -> {})
                                            .factory();
        return new ThreadPoolExecutor(0, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(queueSize), threadFactory,
                                      (_, executor) -> {
                                          MDC.put(MDCInterceptor.GAME_ID, String.valueOf(gameId));
                                          if (executor.isShutdown()) {
                                              LOG.info("Dropping gpg message queued after game closed");
                                          } else {
                                              LOG.warn("Unable to queue gpg message due to full capacity");
                                              gpgDroppedMessageCounter.increment();
                                          }
                                          MDC.remove(MDCInterceptor.GAME_ID);
                                      }) {

            @Override
            protected void afterExecute(Runnable r, @Nullable Throwable t) {
                super.afterExecute(r, t);
                if (t != null) {
                    LOG.warn("Unable to process gpg message", t);
                }
            }
        };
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

        GameStatus gameStatus = switch (state) {
            case LOBBY -> GameStatus.OPEN;
            case LIVE -> GameStatus.PLAYING;
            case INITIALIZING, ENDED -> GameStatus.CLOSED;
        };
        Map<Integer, Set<Integer>> teamPlayerMap = gameSettingsHandler.getTeamPlayerMap();
        Set<GameInfo.Team> teamIds = new HashSet<>();
        Map<Integer, Set<String>> teams = new HashMap<>();

        teamPlayerMap.forEach((teamId, playerIds) -> {
            Set<String> teamPlayerNames = new HashSet<>(playerIds.size());
            Set<Integer> teamPlayerIds = new HashSet<>(playerIds.size());
            playerIds.stream()
                     .map(playerDetailsMap::get)
                     .filter(Objects::nonNull)
                     .filter(playerDetails -> playerDetails.getState() == PlayerConnectionState.CONNECTED)
                     .map(PlayerDetails::getPlayer)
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

        RatingRange ratingRange = details.ratingRange();
        GameVisibility visibility = switch (details.visibility()) {
            case Visibility.Private _ -> GameVisibility.PRIVATE;
            case Visibility.Public _ -> GameVisibility.PUBLIC;
        };
        GameInfo gameInfo = new GameInfo(gameId, gameSettingsHandler.getGameTitle(), details.host().name(),
                                         details.gameType(), gameSettingsHandler.getNumSlots(), numActivePlayers,
                                         visibility, details.password() != null, gameStatus,
                                         details.featuredMod().technicalName(), details.leaderboard().technicalName(),
                                         gameSettingsHandler.getSimMods(), gameSettingsHandler.getMapFolderName(),
                                         hostedAt, launchedAt == null ? null : launchedAt.getEpochSecond(),
                                         ratingRange.min(), ratingRange.max(), ratingRange.enforce(), teams, teamIds);
        return new GameInfoWithFilter(gameInfo, playerGameFilter);
    }

    void initializeDetails(int gameId, String title, String mapName, GameDetails gameDetails) {
        if (details != null || this.gameId != null) {
            throw new IllegalStateException("Game details already set");
        }

        this.gameId = gameId;
        this.details = gameDetails;
        this.gameSettingsHandler.setTitle(title);
        this.gameSettingsHandler.setMapName(mapName);
        this.gameTimerSample = gameTimerProvider.withTags("featuredMod", gameDetails.featuredMod().technicalName(),
                                                          "gameType", gameDetails.gameType().type(), "leaderboard",
                                                          gameDetails.leaderboard().technicalName()).start();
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
                                                                                               lobbyMode,
                                                                                               gameType,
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
        gpgMessageExecutor.execute(() -> {
            MDC.put(MDCInterceptor.SESSION_ID, String.valueOf(message.sessionId()));
            MDC.put(MDCInterceptor.PLAYER_ID, String.valueOf(message.playerId()));
            MDC.put(MDCInterceptor.GAME_ID, String.valueOf(gameId));
            try {
                gpgMessageProcessTimerProvider.withTag("command",
                                                       message.message().content().getClass().getSimpleName())
                                              .record(() -> handleGPGMessage(message));
            } finally {
                MDC.remove(MDCInterceptor.SESSION_ID);
                MDC.remove(MDCInterceptor.PLAYER_ID);
                MDC.remove(MDCInterceptor.GAME_ID);
            }
        });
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
                                                                                 new GameMessage.GameJoinFailed(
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

        gameHandlerRepository.saveLaunchStats(gameId, instantSource.instant(), launchStats, details);
        gameLaunchCreateEmitter.send(new GameLaunchResult.Success(gameId, null));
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
        playerGameFilter = createFilter();
        hostedFuture.complete(null);
        markDirty();
    }

    private PlayerGameFilter createFilter() {
        if (details == null) {
            return PlayerGameFilter.VISIBLE_TO_NONE;
        }
        Visibility visibility = details.visibility();
        RatingRange ratingRange = details.ratingRange();
        Leaderboard leaderboard = details.leaderboard();

        if (!ratingRange.shouldEnforce() &&
            visibility instanceof Visibility.Public(Collection<Integer> foeIds) &&
            foeIds.isEmpty()) {
            return PlayerGameFilter.VISIBLE_TO_ALL;
        }

        return (playerId, ratingFunction) -> playerDetailsMap.containsKey(playerId) ||
                                             (visibility.isVisibleTo(playerId) &&
                                              ratingRange.inRange(ratingFunction.apply(leaderboard)
                                                                                .map(LeaderboardRating::displayedRating)
                                                                                .orElse(0d)));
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
            gameTracker.removeConnectionToGame(playerId, gameId);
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

        if (gameId == null) {
            LOG.warn("Game closed without id");
            return;
        }

        switch (state) {
            case INITIALIZING -> {
                LOG.info("Game cancelled pre initialization");
                gameLaunchFailEmitter.send(new GameLaunchResult.Failure(gameId, null));
            }
            case LOBBY -> {
                LOG.info("Game cancelled pre launch");
                gameLaunchFailEmitter.send(new GameLaunchResult.Failure(gameId, null));
            }
            case LIVE -> onFinish();
        }

        if (details != null) {
            gameEndStateCounterProvider.withTags("featuredMod", details.featuredMod().technicalName(), "gameType",
                                                 details.gameType().type(), "leaderboard",
                                                 details.leaderboard().technicalName(), "state", state.name())
                                       .increment();
        }
        state = State.ENDED;
        if (gameTimerSample != null) {
            gameTimerSample.stop();
        }

        Set.copyOf(playerDetailsMap.keySet()).forEach(this::removePlayer);
        gameTracker.removeGame(this);
        List<Runnable> runnables = gpgMessageExecutor.shutdownNow();
        if (!runnables.isEmpty()) {
            LOG.warn("Game shutdown when gpg messages yet to be processed");
        }
        GameInfoWithFilter gameInfoWithFilter = createGameInfo();
        if (gameInfoWithFilter == null) {
            return;
        }

        playerTracker.stageUpdate(gameInfoWithFilter);
    }

    private void onFinish() {
        if (launchStats == null || gameId == null || details == null) {
            LOG.warn("Game finished without launch stats");
            return;
        }

        Set<TeamResult> teamResults = gameResultsHandler.computeTeamOutcomes(launchStats.playerStats());

        Map<TeamResult.Outcome, Set<TeamResult>> teamsByOutcome = teamResults.stream()
                                                                             .collect(Collectors.groupingBy(
                                                                                     TeamResult::outcome,
                                                                                     Collectors.toSet()));

        LOG.info("Game finished normally");
        GameValidity validity;
        if (desyncs.sum() > 20) {
            validity = GameValidity.TOO_MANY_DESYNCS;
        } else if (teamsByOutcome.containsKey(TeamResult.Outcome.UNKNOWN)) {
            LOG.warn("Unknown result for team");
            validity = GameValidity.UNKNOWN_RESULT;
        } else if (teamsByOutcome.getOrDefault(TeamResult.Outcome.VICTORY, Set.of()).size() > 1) {
            LOG.warn("More than one team declares victory");
            validity = GameValidity.UNKNOWN_RESULT;
        } else if (teamsByOutcome.containsKey(TeamResult.Outcome.DRAW) && teamsByOutcome.size() > 1) {
            LOG.warn("Not all teams declare draw");
            validity = GameValidity.UNKNOWN_RESULT;
        } else {
            validity = launchStats.validity();
        }

        gameHandlerRepository.saveFinishStats(gameId, instantSource.instant(), validity, teamResults);
        gameResultsCreateEmitter.send(new GameResultsCreate(gameId, details.leaderboard().technicalName()));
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

        playerTracker.stageUpdate(gameInfo);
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
