package com.faforever.server.player;

import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.player.dto.LeaderboardRating;
import org.jspecify.annotations.Nullable;

import java.util.function.BiPredicate;
import java.util.function.Function;

@FunctionalInterface
public interface PlayerGameFilter extends BiPredicate<Integer, Function<Leaderboard, @Nullable LeaderboardRating>> {

    PlayerGameFilter VISIBLE_TO_ALL = (_, _) -> true;
    PlayerGameFilter VISIBLE_TO_NONE = (_, _) -> false;

    boolean isVisible(int playerId, Function<Leaderboard, @Nullable LeaderboardRating> ratingFunction);

    @Override
    default boolean test(Integer playerId, Function<Leaderboard, @Nullable LeaderboardRating> ratingFunction) {
        return isVisible(playerId, ratingFunction);
    }
}
