package com.faforever.server.game.instance;

import com.faforever.server.game.dto.GameDetails;

record GameSetup(
        int gameId,
        String title,
        String mapName,
        GameDetails details
) {}
