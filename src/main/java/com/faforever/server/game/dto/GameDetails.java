package com.faforever.server.game.dto;

import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.message.client.dto.GameType;
import org.jspecify.annotations.Nullable;

public record GameDetails(
        Visibility visibility,
        @Nullable String password,
        Leaderboard leaderboard,
        GameType gameType,
        FeaturedMod featuredMod,
        GamePlayer host,
        RatingRange ratingRange
) {}
