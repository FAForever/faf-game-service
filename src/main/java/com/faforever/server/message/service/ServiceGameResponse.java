package com.faforever.server.message.service;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

public record ServiceGameResponse(
        String requestId,
        State state
) {

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME)
    @JsonSubTypes({
            @JsonSubTypes.Type(value = State.Accepted.class, name = "accepted"),
            @JsonSubTypes.Type(value = State.Rejected.class, name = "rejected"),
    })
    public sealed interface State {
        record Accepted(int gameId) implements State {}

        record Rejected() implements State {}
    }

}
