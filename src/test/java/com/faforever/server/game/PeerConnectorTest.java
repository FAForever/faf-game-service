package com.faforever.server.game;

import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.service.OutboundGPGMessage;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

@QuarkusComponentTest
class PeerConnectorTest {

    private static final PeerConnector.Peer HOST = new PeerConnector.Peer(new GamePlayer(1, "host"), 10);
    private static final PeerConnector.Peer JOINER = new PeerConnector.Peer(new GamePlayer(2, "joiner"), 20);
    private static final PeerConnector.Peer PEER_1 = new PeerConnector.Peer(new GamePlayer(3, "peer1"), 30);
    private static final PeerConnector.Peer PEER_2 = new PeerConnector.Peer(new GamePlayer(4, "peer2"), 40);

    @Inject
    PeerConnector peerConnector;

    @InjectMock
    Emitter<OutboundGPGMessage<GPGMessage.Server>> gpgEmitter;

    private static OutboundGPGMessage<GPGMessage.Server> to(PeerConnector.Peer peer, GPGMessage.Server message) {
        return OutboundGPGMessage.forSession(peer.sessionId(), message);
    }

    private static GPGMessage.ConnectToPeer connectTo(PeerConnector.Peer peer, boolean offer) {
        return new GPGMessage.ConnectToPeer(peer.player().name(), peer.player().id(), offer);
    }

    @Test
    void testHostOpensLobbyOnMap() {
        peerConnector.host(HOST.sessionId(), "scmp_007.v0001");

        verify(gpgEmitter).send(to(HOST, new GPGMessage.HostGame("scmp_007.v0001")));
        verifyNoMoreInteractions(gpgEmitter);
    }

    @Test
    void testJoinWithoutOtherPeersJoinsHostThenConnectsHost() {
        peerConnector.join(HOST, JOINER, List.of());

        InOrder inOrder = inOrder(gpgEmitter);
        inOrder.verify(gpgEmitter)
               .send(to(JOINER, new GPGMessage.JoinGame(HOST.player().name(), HOST.player().id())));
        inOrder.verify(gpgEmitter).send(to(HOST, connectTo(JOINER, true)));
        verifyNoMoreInteractions(gpgEmitter);
    }

    @Test
    void testJoinConnectsJoinerToEachPeer() {
        peerConnector.join(HOST, JOINER, List.of(PEER_1, PEER_2));

        verify(gpgEmitter).send(to(JOINER, new GPGMessage.JoinGame(HOST.player().name(), HOST.player().id())));
        verify(gpgEmitter).send(to(HOST, connectTo(JOINER, true)));
        verify(gpgEmitter).send(to(JOINER, connectTo(PEER_1, true)));
        verify(gpgEmitter).send(to(PEER_1, connectTo(JOINER, false)));
        verify(gpgEmitter).send(to(JOINER, connectTo(PEER_2, true)));
        verify(gpgEmitter).send(to(PEER_2, connectTo(JOINER, false)));
        verifyNoMoreInteractions(gpgEmitter);
    }

    @Test
    void testJoinSkipsHostAndJoinerAmongPeers() {
        peerConnector.join(HOST, JOINER, List.of(HOST, JOINER, PEER_1));

        verify(gpgEmitter).send(to(JOINER, new GPGMessage.JoinGame(HOST.player().name(), HOST.player().id())));
        verify(gpgEmitter).send(to(HOST, connectTo(JOINER, true)));
        verify(gpgEmitter).send(to(JOINER, connectTo(PEER_1, true)));
        verify(gpgEmitter).send(to(PEER_1, connectTo(JOINER, false)));
        verifyNoMoreInteractions(gpgEmitter);
    }

    @Test
    void testRelayIceSendsToReceiverFromSender() {
        peerConnector.relayIce(HOST.player().id(), JOINER, "candidate");

        verify(gpgEmitter).send(to(JOINER, new GPGMessage.IceMsg(HOST.player().id(), "candidate")));
        verifyNoMoreInteractions(gpgEmitter);
    }

    @Test
    void testDisconnectTellsEachPeer() {
        peerConnector.disconnect(JOINER.player().id(), List.of(HOST, PEER_1));

        verify(gpgEmitter).send(to(HOST, new GPGMessage.DisconnectFromPeer(JOINER.player().id())));
        verify(gpgEmitter).send(to(PEER_1, new GPGMessage.DisconnectFromPeer(JOINER.player().id())));
        verifyNoMoreInteractions(gpgEmitter);
    }

    @Test
    void testDisconnectWithoutPeersSendsNothing() {
        peerConnector.disconnect(JOINER.player().id(), List.of());

        verifyNoInteractions(gpgEmitter);
    }
}
