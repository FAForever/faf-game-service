package com.faforever.server.game;

import com.faforever.server.message.client.dto.GameType;

import java.time.Instant;

sealed interface PlayerGameState {

    record Playing(int gameId) implements PlayerGameState {}

    record Launching(LaunchId launchId) implements PlayerGameState {}

    record Locked(
            GameType.ServiceControlled gameType,
            Instant expirationTime
    ) implements PlayerGameState {

        /**
         * Whether the lock no longer blocks other transitions. The lock is still in force at exactly its expiration
         * time.
         */
        boolean isExpired(Instant now) {
            return now.isAfter(expirationTime);
        }
    }

    sealed interface LaunchId {
        record Host(String requestId) implements LaunchId {}

        record Service(String requestId) implements LaunchId {}
    }
}
