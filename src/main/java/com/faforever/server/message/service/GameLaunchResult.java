package com.faforever.server.message.service;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.Set;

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

    /// @param failedPlayerIds the players who didn't reach the lobby in time or closed their game before it launched
    record Failure(
            int gameId,
            Set<Integer> failedPlayerIds
    ) implements GameLaunchResult {

        public Failure {
            failedPlayerIds = Set.copyOf(failedPlayerIds);
        }
    }

}
