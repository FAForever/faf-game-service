package com.faforever.server.message.service;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import jakarta.annotation.Nullable;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME)
@JsonSubTypes({
        @JsonSubTypes.Type(value = GameLaunchResult.Success.class, name = "success"),
        @JsonSubTypes.Type(value = GameLaunchResult.Failure.class, name = "failure"),
})
public sealed interface GameLaunchResult {

    int gameId();

    @Nullable
    String requestId();

    record Success(
            int gameId,
            @Nullable
            String requestId
    ) implements GameLaunchResult {}

    record Failure(
            int gameId,
            @Nullable
            String requestId
    ) implements GameLaunchResult {}

}
