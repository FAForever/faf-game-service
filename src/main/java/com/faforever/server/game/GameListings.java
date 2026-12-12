package com.faforever.server.game;

import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.RatingRange;
import com.faforever.server.game.dto.Visibility;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.player.GameInfoWithFilter;
import com.faforever.server.player.PlayerGameFilter;
import com.faforever.server.player.dto.LeaderboardRating;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/**
 * Builds how a game is listed to players in the lobby, and who it is listed to.
 */
final class GameListings {

    private GameListings() {}

    /**
     * Creates the lobby listing of a game.
     *
     * @param connectedPlayerProvider looks up a player of the game by id, returning null if they are not connected to it
     */
    static GameInfoWithFilter createGameInfo(int gameId, GameDetails details, GameHandler.State state,
                                             GameSettingsHandler settings,
                                             IntFunction<@Nullable GamePlayer> connectedPlayerProvider,
                                             @Nullable Instant hostedAt, @Nullable Instant launchedAt,
                                             PlayerGameFilter filter) {
        GameStatus gameStatus = switch (state) {
            case LOBBY -> GameStatus.OPEN;
            case LIVE -> GameStatus.PLAYING;
            case INITIALIZING, ENDED -> GameStatus.CLOSED;
        };
        Set<GameInfo.Team> teamIds = new HashSet<>();
        Map<Integer, Set<String>> teams = new HashMap<>();

        settings.getTeamPlayerMap().forEach((teamId, playerIds) -> {
            Set<String> teamPlayerNames = new HashSet<>(playerIds.size());
            Set<Integer> teamPlayerIds = new HashSet<>(playerIds.size());
            playerIds.stream()
                     .map(connectedPlayerProvider::apply)
                     .filter(Objects::nonNull)
                     .forEach(player -> {
                         teamPlayerNames.add(player.name());
                         teamPlayerIds.add(player.id());
                     });
            teams.put(teamId, teamPlayerNames);
            teamIds.add(new GameInfo.Team(teamId, teamPlayerIds));
        });

        int numActivePlayers = (int) teamIds.stream()
                                            .filter(team -> team.teamId() > 0)
                                            .map(GameInfo.Team::playerIds)
                                            .mapToLong(Collection::size)
                                            .sum();

        RatingRange ratingRange = details.ratingRange();
        GameVisibility visibility = switch (details.visibility()) {
            case Visibility.Private _ -> GameVisibility.PRIVATE;
            case Visibility.Public _ -> GameVisibility.PUBLIC;
        };
        GameInfo gameInfo = new GameInfo(gameId, settings.getGameTitle(), details.host().name(), details.gameType(),
                                         settings.getNumSlots(), numActivePlayers, visibility,
                                         details.password() != null, gameStatus,
                                         details.featuredMod().technicalName(), details.leaderboard().technicalName(),
                                         settings.getSimMods(), settings.getMapFolderName(), hostedAt,
                                         launchedAt == null ? null : launchedAt.getEpochSecond(), ratingRange.min(),
                                         ratingRange.max(), ratingRange.enforce(), teams, teamIds);
        return new GameInfoWithFilter(gameInfo, filter);
    }

    /**
     * Creates the filter of who a hosted game is listed to. Players in the game always see it; anyone else must be
     * allowed by its visibility and within its rating range.
     *
     * @param isInGame whether the player with the given id is part of the game
     */
    static PlayerGameFilter createFilter(GameDetails details, IntPredicate isInGame) {
        Visibility visibility = details.visibility();
        RatingRange ratingRange = details.ratingRange();
        Leaderboard leaderboard = details.leaderboard();

        if (!ratingRange.shouldEnforce() &&
            visibility instanceof Visibility.Public(Collection<Integer> foeIds) &&
            foeIds.isEmpty()) {
            return PlayerGameFilter.VISIBLE_TO_ALL;
        }

        return (playerId, ratingFunction) -> isInGame.test(playerId) ||
                                             (visibility.isVisibleTo(playerId) &&
                                              ratingRange.inRange(ratingFunction.apply(leaderboard)
                                                                                .map(LeaderboardRating::displayedRating)
                                                                                .orElse(0d)));
    }
}
