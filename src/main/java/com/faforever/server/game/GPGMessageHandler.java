package com.faforever.server.game;

import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.service.InboundGPGMessage;
import io.micrometer.core.annotation.Timed;
import io.smallrye.common.annotation.RunOnVirtualThread;
import io.smallrye.reactive.messaging.annotations.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.reactive.messaging.Incoming;

/// Delivers GPG messages from players to the game they are playing.
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
class GPGMessageHandler {

    private final PlayerGameStateRegistry playerGameStates;

    @Incoming("gpg-inbound")
    @Timed(value = "faf.gpg.messages.delegated", histogram = true)
    @RunOnVirtualThread
    @Blocking
    void handleGPGMessage(InboundGPGMessage<GPGMessage.Client> message) {
        GameHandler gameHandler = playerGameStates.getGame(message.playerId());
        if (gameHandler == null) {
            LOG.warn("Received message from player not in an active game: {}", message);
            return;
        }

        gameHandler.accept(message);
    }
}
