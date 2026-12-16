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

    record Gone(
            int playerId,
            long sessionId
    ) implements PlayerSessionLifecycleEvent {}
}
