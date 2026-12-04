package com.faforever.server.message.service;

import jakarta.annotation.Nullable;

public record GameLaunchCreate(
        int gameId,
        @Nullable
        String requestId
) {}
