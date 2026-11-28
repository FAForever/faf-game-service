package com.faforever.server.domain;

import jakarta.persistence.EnumeratedValue;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum GameVictory {
    DEMORALIZATION("DEMORALIZATION"),
    DOMINATION("DOMINATION"),
    ERADICATION("ERADICATION"),
    SANDBOX("SANDBOX"),
    DECAPITATION("DECAPITATION");

    @EnumeratedValue
    private final String value;
}
