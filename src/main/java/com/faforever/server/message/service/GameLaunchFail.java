package com.faforever.server.message.service;

import jakarta.annotation.Nullable;

public record GameLaunchFail(
        int gameId,
        @Nullable
        String requestId
) {}
