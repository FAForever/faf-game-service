package com.faforever.server.game;

import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.service.OutboundGPGMessage;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;

import java.util.Collection;

/**
 * Tells players' game clients how to connect to each other: who hosts, who joins whom, how ICE messages are relayed
 * between peers, and when to drop a peer that left.
 */
@Slf4j
@ApplicationScoped
class PeerConnector {

    private final Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter;

    PeerConnector(@Channel("lobby-outbound") Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter) {
        this.gpgEmitter = gpgEmitter;
    }

    /**
     * Has the host's game client open the lobby on the given map.
     */
    void host(long hostSessionId, String mapFolderName) {
        LOG.info("Hosting game");
        send(hostSessionId, new GPGMessage.HostGame(mapFolderName));
    }

    /**
     * Has the joining player join the host, and connects them to every other peer. The joiner initiates the
     * connection to the host and to each other peer; each other peer only accepts the joiner's connection.
     *
     * @param peers the peers to connect the joiner to; the host and the joiner themselves are skipped
     */
    void join(Peer host, Peer joiner, Collection<Peer> peers) {
        LOG.info("Joining game");

        send(joiner.sessionId(), new GPGMessage.JoinGame(host.player().name(), host.player().id()));
        send(host.sessionId(), new GPGMessage.ConnectToPeer(joiner.player().name(), joiner.player().id(), true));
        for (Peer peer : peers) {
            int peerId = peer.player().id();
            if (peerId == host.player().id() || peerId == joiner.player().id()) {
                continue;
            }

            send(joiner.sessionId(), new GPGMessage.ConnectToPeer(peer.player().name(), peerId, true));
            send(peer.sessionId(), new GPGMessage.ConnectToPeer(joiner.player().name(), joiner.player().id(), false));
        }
    }

    /**
     * Forwards an ICE message from the sending player to the receiving peer.
     */
    void relayIce(int senderId, Peer receiver, String iceMessage) {
        LOG.debug("ICE message for player {}: {}", receiver.player().id(), iceMessage);
        send(receiver.sessionId(), new GPGMessage.IceMsg(senderId, iceMessage));
    }

    /**
     * Has each of the peers drop their connection to a player that left.
     */
    void disconnect(int leavingPlayerId, Collection<Peer> peers) {
        peers.forEach(peer -> send(peer.sessionId(), new GPGMessage.DisconnectFromPeer(leavingPlayerId)));
    }

    private void send(long sessionId, GPGMessage.Server message) {
        gpgEmitter.send(OutboundGPGMessage.forSession(sessionId, message));
    }

    /**
     * A player as reachable through the session they are currently connected with.
     */
    record Peer(
            GamePlayer player,
            long sessionId
    ) {}
}
