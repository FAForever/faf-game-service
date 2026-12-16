package com.faforever.server.game.event;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.stat.GameFinishStats;
import com.faforever.server.game.dto.stat.GameLaunchStats;

import java.time.Instant;

public sealed interface GameLifecycleEvent extends GameEvent {

    sealed interface Closed extends GameLifecycleEvent {}

    record Launched(
            int gameId,
            GameDetails details,
            Instant launchedAt,
            GameLaunchStats launchStats
    ) implements GameLifecycleEvent {}

    record Finished(
            int gameId,
            GameDetails details,
            Instant endedAt,
            GameFinishStats finishStats
    ) implements GameLifecycleEvent.Closed {}

    record Cancelled(
            int gameId
    ) implements GameLifecycleEvent.Closed {}

}
