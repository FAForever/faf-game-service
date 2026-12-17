package com.faforever.server.player.event;

import com.faforever.server.player.dto.LeaderboardRating;

import java.util.Map;

public sealed interface PlayerSessionLifecycleEvent extends PlayerEvent {

    record New(
            int playerId,
            long sessionId,
            Map<Integer, LeaderboardRating> initialRatings
    ) implements PlayerSessionLifecycleEvent {
        public New {
            initialRatings = Map.copyOf(initialRatings);
        }
    }

    /// A session that was already open, reported again by the lobby gateway: when this service starts and asks for
    /// every open session, or to extend the session's expiry.
    record Existing(
            int playerId,
            long sessionId
    ) implements PlayerSessionLifecycleEvent {}

    record Gone(
            int playerId,
            long sessionId
    ) implements PlayerSessionLifecycleEvent {}
}
