package com.faforever.server.game;

import com.faforever.server.game.instance.GameHandler;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.service.InboundGPGMessage;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
class GPGMessageHandlerTest {

    private static final int PLAYER_ID = 1;
    private static final long SESSION_ID = 10;
    private static final InboundGPGMessage<GPGMessage.Client> MESSAGE =
            new InboundGPGMessage<>(SESSION_ID, PLAYER_ID, new GPGMessage.Wrapped<>(new GPGMessage.Chat("hello")));

    @Inject
    GPGMessageHandler gpgMessageHandler;

    @InjectMock
    PlayerGameStateRegistry playerGameStates;
    @InjectMock
    GameMetrics gameMetrics;

    private final GameHandler gameHandler = Mockito.mock(GameHandler.class);

    @Test
    void testMessageDeliveredToPlayersGame() {
        when(playerGameStates.getGame(PLAYER_ID)).thenReturn(gameHandler);

        gpgMessageHandler.handleGPGMessage(MESSAGE);

        verify(gameHandler).accept(MESSAGE);
    }

    @Test
    void testMessageFromPlayerNotInGameDropped() {
        gpgMessageHandler.handleGPGMessage(MESSAGE);

        verifyNoInteractions(gameHandler);
        verify(gameMetrics).gpgMessageNotActive(MESSAGE.message().content().getClass().getSimpleName());
    }
}
