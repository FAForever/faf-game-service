package com.faforever.server.message.service;

import com.faforever.server.message.client.dto.GameType;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.time.Duration;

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
