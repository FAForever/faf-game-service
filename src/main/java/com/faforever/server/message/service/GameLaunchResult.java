package com.faforever.server.message.service;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME)
@JsonSubTypes({
        @JsonSubTypes.Type(value = GameLaunchResult.Success.class, name = "success"),
        @JsonSubTypes.Type(value = GameLaunchResult.Failure.class, name = "failure"),
})
public sealed interface GameLaunchResult {

    int gameId();

    record Success(
            int gameId
    ) implements GameLaunchResult {}

    record Failure(
            int gameId
    ) implements GameLaunchResult {}

}
