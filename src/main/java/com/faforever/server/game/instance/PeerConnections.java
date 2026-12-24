package com.faforever.server.game.instance;

import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.message.client.GPGMessage;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/// The peer connections each player's game reports having established with the other players' games.
///
/// Every player reports its own side of a connection, so a connection one player reports says nothing about what its
/// peer reported. Not thread safe: [GameHandler] only uses it with the game lock held.
@Slf4j
class PeerConnections {

    private final Map<Integer, Set<Integer>> establishedPeers = new HashMap<>();

    /// @return whether the connection was not already recorded
    boolean handleEstablishedPeer(int playerId, GPGMessage.EstablishedPeer establishedPeer) {
        Integer peerId = parsePeerId(playerId, establishedPeer.uid());
        if (peerId == null) {
            return false;
        }

        boolean added = establishedPeers.computeIfAbsent(playerId, _ -> new HashSet<>()).add(peerId);
        LOG.debug("Player {} established a connection to peer {}", playerId, peerId);
        return added;
    }

    boolean handleDisconnectedPeer(int playerId, GPGMessage.DisconnectedPeer disconnectedPeer) {
        Integer peerId = parsePeerId(playerId, disconnectedPeer.uid());
        if (peerId == null) {
            return false;
        }

        LOG.debug("Player {} lost the connection to peer {}", playerId, peerId);
        return removeConnection(playerId, peerId);
    }

    void removePlayer(int playerId) {
        establishedPeers.remove(playerId);
        Set.copyOf(establishedPeers.keySet()).forEach(otherPlayerId -> removeConnection(otherPlayerId, playerId));
    }

    boolean isFullyConnected(int playerId, Collection<Integer> playerIds) {
        Set<Integer> peers = establishedPeers.getOrDefault(playerId, Set.of());
        return playerIds.stream().allMatch(peerId -> peerId == playerId || peers.contains(peerId));
    }

    Set<Integer> notFullyConnected(Collection<Integer> playerIds) {
        return playerIds.stream()
                        .filter(playerId -> !isFullyConnected(playerId, playerIds))
                        .collect(Collectors.toSet());
    }

    List<GameSnapshot.PeerConnections> snapshot() {
        return establishedPeers.entrySet()
                               .stream()
                               .map(entry -> new GameSnapshot.PeerConnections(entry.getKey(), entry.getValue()))
                               .toList();
    }

    void restore(List<GameSnapshot.PeerConnections> peerConnections) {
        establishedPeers.clear();
        peerConnections.forEach(connections -> establishedPeers.computeIfAbsent(connections.playerId(),
                                                                                _ -> new HashSet<>())
                                                               .addAll(connections.establishedPeerIds()));
    }

    private boolean removeConnection(int playerId, int peerId) {
        Set<Integer> peers = establishedPeers.get(playerId);
        if (peers == null || !peers.remove(peerId)) {
            return false;
        }
        if (peers.isEmpty()) {
            establishedPeers.remove(playerId);
        }
        return true;
    }

    private static @Nullable Integer parsePeerId(int playerId, String uid) {
        try {
            int peerId = Integer.parseInt(uid.strip());
            if (peerId == playerId) {
                LOG.warn("Player {} reported a peer connection to themselves", playerId);
                return null;
            }
            return peerId;
        } catch (NumberFormatException _) {
            LOG.warn("Player {} reported a peer connection to invalid peer '{}'", playerId, uid);
            return null;
        }
    }
}
