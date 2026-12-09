package com.faforever.server.message.service;

import com.faforever.server.message.client.dto.GameType;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.time.Duration;

/**
 * Request from a service to lock or unlock a player for a service controlled game type, so that the player cannot
 * host, join or be launched into any other game while the service prepares a game for them.
 *
 * <p>A lock ends when it expires, when it is released, when the player's session ends, or when a
 * {@link ServiceGameRequest} for the player is processed. A launch request consumes the lock even if the launch is
 * rejected; see {@link ServiceGameRequest} for details.
 */
public record PlayerLockRequest(
        String requestId,
        int playerId,
        GameType.ServiceControlled gameType,
        Action action
) {

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME)
    @JsonSubTypes({
            @JsonSubTypes.Type(value = PlayerLockRequest.Action.Acquire.class, name = "acquire"),
            @JsonSubTypes.Type(value = PlayerLockRequest.Action.Release.class, name = "release"),
    })
    public sealed interface Action {
        record Acquire(
                @JsonFormat(shape = JsonFormat.Shape.NUMBER_INT)
                Duration secondsToExpiry
        ) implements Action {}

        record Release() implements Action {}
    }

}
