package com.faforever.server.domain;

import jakarta.persistence.EnumeratedValue;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum GameOutcome {
    VICTORY("VICTORY"),
    DEFEAT("DEFEAT"),
    DRAW("DRAW"),
    UNKNOWN("UNKNOWN");

    @EnumeratedValue
    private final String value;
}
