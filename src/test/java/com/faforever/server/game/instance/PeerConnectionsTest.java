package com.faforever.server.game.instance;

import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.message.client.GPGMessage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

class PeerConnectionsTest {

    static final int PLAYER_1 = 1;
    static final int PLAYER_2 = 2;
    static final int PLAYER_3 = 3;
    static final Set<Integer> ALL_PLAYERS = Set.of(PLAYER_1, PLAYER_2, PLAYER_3);

    private final PeerConnections peerConnections = new PeerConnections();

    private boolean establish(int playerId, int peerId) {
        return peerConnections.handleEstablishedPeer(playerId, new GPGMessage.EstablishedPeer(String.valueOf(peerId)));
    }

    private boolean disconnect(int playerId, int peerId) {
        return peerConnections.handleDisconnectedPeer(playerId,
                                                      new GPGMessage.DisconnectedPeer(String.valueOf(peerId)));
    }

    private void connectAll() {
        ALL_PLAYERS.forEach(playerId -> ALL_PLAYERS.stream()
                                                   .filter(peerId -> !peerId.equals(playerId))
                                                   .forEach(peerId -> establish(playerId, peerId)));
    }

    @Test
    void testPlayerWithoutConnectionsIsNotFullyConnected() {
        assertThat(peerConnections.isFullyConnected(PLAYER_1, ALL_PLAYERS), is(false));
    }

    @Test
    void testPlayerAloneIsFullyConnected() {
        assertThat(peerConnections.isFullyConnected(PLAYER_1, Set.of(PLAYER_1)), is(true));
    }

    @Test
    void testPlayerConnectedToEveryPeerIsFullyConnected() {
        establish(PLAYER_1, PLAYER_2);
        establish(PLAYER_1, PLAYER_3);

        assertThat(peerConnections.isFullyConnected(PLAYER_1, ALL_PLAYERS), is(true));
    }

    @Test
    void testPlayerMissingAPeerIsNotFullyConnected() {
        establish(PLAYER_1, PLAYER_2);

        assertThat(peerConnections.isFullyConnected(PLAYER_1, ALL_PLAYERS), is(false));
    }

    /// Each side reports its own connection, so a peer's report doesn't connect the player.
    @Test
    void testPeerReportDoesNotConnectPlayer() {
        establish(PLAYER_2, PLAYER_1);

        assertThat(peerConnections.isFullyConnected(PLAYER_1, Set.of(PLAYER_1, PLAYER_2)), is(false));
        assertThat(peerConnections.isFullyConnected(PLAYER_2, Set.of(PLAYER_1, PLAYER_2)), is(true));
    }

    @Test
    void testConnectionsToPlayersNotConsideredAreIgnored() {
        establish(PLAYER_1, PLAYER_2);
        establish(PLAYER_1, 99);

        assertThat(peerConnections.isFullyConnected(PLAYER_1, Set.of(PLAYER_1, PLAYER_2)), is(true));
    }

    @Test
    void testDisconnectedPeerIsNoLongerConnected() {
        connectAll();

        assertThat(disconnect(PLAYER_1, PLAYER_3), is(true));

        assertThat(peerConnections.notFullyConnected(ALL_PLAYERS), containsInAnyOrder(PLAYER_1));
    }

    @Test
    void testReestablishedPeerIsConnectedAgain() {
        connectAll();
        disconnect(PLAYER_1, PLAYER_3);

        establish(PLAYER_1, PLAYER_3);

        assertThat(peerConnections.notFullyConnected(ALL_PLAYERS), is(empty()));
    }

    @Test
    void testNotFullyConnectedListsEveryPlayerMissingAConnection() {
        establish(PLAYER_1, PLAYER_2);
        establish(PLAYER_1, PLAYER_3);
        establish(PLAYER_2, PLAYER_1);
        establish(PLAYER_2, PLAYER_3);
        establish(PLAYER_3, PLAYER_1);

        assertThat(peerConnections.notFullyConnected(ALL_PLAYERS), containsInAnyOrder(PLAYER_3));
    }

    @Test
    void testDuplicateReportsAreNotChanges() {
        assertThat(establish(PLAYER_1, PLAYER_2), is(true));
        assertThat(establish(PLAYER_1, PLAYER_2), is(false));
        assertThat(disconnect(PLAYER_1, PLAYER_2), is(true));
        assertThat(disconnect(PLAYER_1, PLAYER_2), is(false));
    }

    @Test
    void testInvalidPeerIdsAreIgnored() {
        assertThat(peerConnections.handleEstablishedPeer(PLAYER_1, new GPGMessage.EstablishedPeer("abc")), is(false));
        assertThat(peerConnections.handleDisconnectedPeer(PLAYER_1, new GPGMessage.DisconnectedPeer("")), is(false));
        assertThat(establish(PLAYER_1, PLAYER_1), is(false));

        assertThat(peerConnections.snapshot(), is(empty()));
    }

    @Test
    void testRemovedPlayerConnectionsAreForgotten() {
        connectAll();

        peerConnections.removePlayer(PLAYER_3);

        assertThat(peerConnections.notFullyConnected(Set.of(PLAYER_1, PLAYER_2)), is(empty()));
        assertThat(peerConnections.notFullyConnected(ALL_PLAYERS), containsInAnyOrder(ALL_PLAYERS.toArray()));
        assertThat(peerConnections.snapshot(),
                   containsInAnyOrder(new GameSnapshot.PeerConnections(PLAYER_1, Set.of(PLAYER_2)),
                                      new GameSnapshot.PeerConnections(PLAYER_2, Set.of(PLAYER_1))));
    }

    @Test
    void testPlayerWithoutConnectionsLeftIsNotRecorded() {
        establish(PLAYER_1, PLAYER_2);
        disconnect(PLAYER_1, PLAYER_2);

        assertThat(peerConnections.snapshot(), is(empty()));
    }

    @Test
    void testSnapshotRestoresConnections() {
        establish(PLAYER_1, PLAYER_2);
        establish(PLAYER_1, PLAYER_3);
        establish(PLAYER_2, PLAYER_1);
        List<GameSnapshot.PeerConnections> snapshot = peerConnections.snapshot();
        PeerConnections restored = new PeerConnections();
        restored.handleEstablishedPeer(PLAYER_3, new GPGMessage.EstablishedPeer(String.valueOf(PLAYER_1)));

        restored.restore(snapshot);

        assertThat(restored.snapshot(), containsInAnyOrder(snapshot.toArray()));
        assertThat(restored.notFullyConnected(ALL_PLAYERS), containsInAnyOrder(PLAYER_2, PLAYER_3));
    }
}
