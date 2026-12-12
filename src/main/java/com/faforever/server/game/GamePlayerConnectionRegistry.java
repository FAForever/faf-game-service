package com.faforever.server.game;

import com.faforever.server.game.dto.GamePlayer;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The players of one game and how each is connected to it. A player who is still connecting, or who disconnected,
 * times out after {@link #PLAYER_TIMEOUT} unless they connect again first.
 */
@Slf4j
class GamePlayerConnectionRegistry {

    static final Duration PLAYER_TIMEOUT = Duration.ofMinutes(2);

    private final PeerConnector peerConnector;
    private final ScheduledExecutorService scheduledExecutorService;
    private final Runnable onStateChanged;
    private final IntConsumer onPlayerGone;
    private final Runnable onAllGone;
    private final Runnable onHostConnected;
    private final Supplier<String> mapNameSuppler;

    private final CompletableFuture<PlayerConnection> hostConnectedFuture = new CompletableFuture<>();
    private final Map<Integer, PlayerConnection> connections = new ConcurrentHashMap<>();

    private Future<?> allDisconnectedFuture = CompletableFuture.completedFuture(null);
    private @Nullable Integer hostId;

    /**
     * @param onStateChanged called whenever a player's connection state changes
     * @param onPlayerGone   called with the id of a player who left
     */
    GamePlayerConnectionRegistry(PeerConnector peerConnector, ScheduledExecutorService scheduledExecutorService,
                                 Runnable onStateChanged, IntConsumer onPlayerGone, Runnable onAllGone,
                                 Runnable onHostConnected, Supplier<String> mapNameSuppler) {
        this.peerConnector = peerConnector;
        this.scheduledExecutorService = scheduledExecutorService;
        this.onStateChanged = onStateChanged;
        this.onPlayerGone = onPlayerGone;
        this.onAllGone = onAllGone;
        this.onHostConnected = onHostConnected;
        this.mapNameSuppler = mapNameSuppler;
    }

    void setHostId(int hostId) {
        this.hostId = hostId;
    }

    /**
     * Adds a player who is now connecting to the game, replacing any connection they already had.
     */
    void add(GamePlayer player, long sessionId) {
        PlayerConnection connection = new PlayerConnection(player, sessionId);
        connections.put(player.id(), connection);
    }

    boolean contains(int playerId) {
        return connections.containsKey(playerId);
    }

    boolean newPlayerSession(int playerId, long sessionId) {
        PlayerConnection playerConnection = connections.get(playerId);
        if (playerConnection == null) {
            LOG.warn("Trying to update session for player that is not connected to the game");
            return false;
        }
        playerConnection.setSessionId(sessionId);
        playerConnection.setConnectedToServer(true);
        return true;
    }

    void disconnect(int playerId, long sessionId) {
        PlayerConnection playerConnection = connections.get(playerId);
        if (playerConnection == null || playerConnection.getSessionId() != sessionId) {
            return;
        }

        playerConnection.setConnectedToServer(false);
    }

    void connect(int playerId, long sessionId) {
        PlayerConnection playerConnection = connections.get(playerId);
        if (playerConnection == null || playerConnection.getSessionId() != sessionId) {
            return;
        }

        playerConnection.connectToGame();
    }

    void end(int playerId, long sessionId) {
        PlayerConnection playerConnection = connections.get(playerId);
        if (playerConnection == null || playerConnection.getSessionId() != sessionId) {
            return;
        }

        removePlayerConnection(playerConnection);
    }

    /**
     * @return the player with the given id if they are connected to the game, otherwise null
     */
    @Nullable GamePlayer getConnectedPlayer(int playerId) {
        PlayerConnection connection = connections.get(playerId);
        if (connection == null || !connection.isConnectedToGame()) {
            return null;
        }
        return connection.getPlayer();
    }

    List<PeerConnector.Peer> connectedPeers() {
        return connections.values()
                          .stream()
                          .filter(PlayerConnection::isConnectedToGame)
                          .map(PlayerConnection::toPeer)
                          .toList();
    }

    private void checkAllGone() {
        Map<Boolean, List<PlayerConnection>> playersByConnectedToServer = connections.values()
                                                                                     .stream()
                                                                                     .collect(Collectors.partitioningBy(
                                                                                             PlayerConnection::isConnectedToServer));
        if (playersByConnectedToServer.isEmpty()) {
            onAllGone.run();
        } else if (playersByConnectedToServer.getOrDefault(true, List.of()).isEmpty()) {
            if (allDisconnectedFuture.isDone()) {
                allDisconnectedFuture = scheduledExecutorService.schedule(onAllGone, 5, TimeUnit.MINUTES);
            }
        }
    }

    private void removePlayerConnection(PlayerConnection playerConnection) {
        if (Objects.equals(playerConnection.getPlayer().id(), hostId)) {
            hostConnectedFuture.cancel(false);
        }

        playerConnection.stopTimeout();
        peerConnector.disconnect(playerConnection.getPlayer().id(), connectedPeers());
        if (connections.remove(playerConnection.getPlayer().id(), playerConnection)) {
            onPlayerGone.accept(playerConnection.getPlayer().id());
        }
        checkAllGone();
    }

    void relayIce(int playerId, int receiverId, String message) {
        PlayerConnection receiver = connections.get(receiverId);
        if (receiver == null) {
            LOG.debug("ICE message for player {} not in game", receiverId);
            return;
        }
        peerConnector.relayIce(playerId, receiver.toPeer(), message);
    }

    @Getter
    private class PlayerConnection {
        private final GamePlayer player;

        private long sessionId;
        private boolean connectedToGame;
        private boolean connectedToServer = true;
        private final Future<?> timeoutFuture = scheduleTimeout();

        private PlayerConnection(GamePlayer player, long sessionId) {
            this.player = player;
            this.sessionId = sessionId;
        }

        private void setSessionId(long sessionId) {
            this.sessionId = sessionId;
        }

        private void setConnectedToServer(boolean value) {
            connectedToServer = value;
            if (connectedToServer) {
                allDisconnectedFuture.cancel(false);
            } else {
                checkAllGone();
            }
        }

        private boolean isConnectedToServer() {
            return connectedToServer;
        }

        private boolean isConnectedToGame() {
            return connectedToGame;
        }

        /**
         * Moves the player to the given state. Connecting and disconnected players start timing out; connected and
         * ended players stop.
         */
        private void connectToGame() {
            if (connectedToGame) {
                LOG.warn("Connecting player to game already marked as connected to game");
                return;
            }
            connectedToGame = true;
            stopTimeout();
            onStateChanged.run();
            if (Objects.equals(player.id(), hostId)) {
                peerConnector.host(sessionId, mapNameSuppler.get());
                onHostConnected.run();
                hostConnectedFuture.complete(this);
            } else {
                hostConnectedFuture.thenAccept(
                        hostConnection -> peerConnector.join(hostConnection.toPeer(), toPeer(), connectedPeers()));
            }
        }

        private void stopTimeout() {
            timeoutFuture.cancel(false);
        }

        private PeerConnector.Peer toPeer() {
            return new PeerConnector.Peer(player, sessionId);
        }

        private Future<?> scheduleTimeout() {
            return scheduledExecutorService.schedule(() -> {
                if (!connectedToGame) {
                    removePlayerConnection(this);
                }
            }, PLAYER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        }
    }
}
