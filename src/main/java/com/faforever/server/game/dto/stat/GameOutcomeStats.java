package com.faforever.server.game.dto.stat;

import com.faforever.server.domain.GameValidity;
import org.jspecify.annotations.Nullable;

import java.util.Set;

public sealed interface GameOutcomeStats {

    GameValidity validity();

    record NonCoop(
            GameValidity validity,
            Set<TeamResult> teamResults
    ) implements GameOutcomeStats {}

    record Coop(
            GameValidity validity,
            String mapName,
            int numPlayers,
            @Nullable
            GameOperationResult operationResult
    ) implements GameOutcomeStats {}

}
