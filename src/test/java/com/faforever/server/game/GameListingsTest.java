package com.faforever.server.game;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.message.client.dto.GameInfo;
import com.faforever.server.message.client.dto.GameStatus;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.GameVisibility;
import com.faforever.server.player.PlayerGameFilter;
import com.faforever.server.player.dto.LeaderboardRating;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@NullMarked
class GameListingsTest {

    private static final int GAME_ID = 101;
    private static final GamePlayer HOST = new GamePlayer(1, "host");
    private static final GamePlayer PLAYER = new GamePlayer(2, "player");
    private static final GamePlayer OTHER = new GamePlayer(3, "other");
    private static final Leaderboard GLOBAL = new Leaderboard(1, "global");
    private static final FeaturedMod FAF_MOD = new FeaturedMod(1, "faf");
    private static final RatingRange NO_RATING_RANGE = new RatingRange(false, null, null);
    private static final RatingRange ENFORCED_RANGE = new RatingRange(true, 1000, 2000);
    private static final String TITLE = "title";
    private static final String MAP_FOLDER_NAME = "scmp_007.v0001";
    private static final int NUM_SLOTS = 8;
    private static final int OBSERVERS = 0;
    private static final int TEAM_1 = 2;
    private static final int TEAM_2 = 3;
    private static final Instant HOSTED_AT = Instant.parse("2026-01-01T10:00:00Z");
    private static final Instant LAUNCHED_AT = Instant.parse("2026-01-01T10:05:00Z");

    private static GameDetails gameDetails(Visibility visibility, @Nullable String password, RatingRange ratingRange) {
        return new GameDetails(visibility, password, GLOBAL, GameType.PlayerControlled.CUSTOM, FAF_MOD, HOST,
                               ratingRange);
    }

    private static GameDetails publicGame() {
        return gameDetails(new Visibility.Public(Set.of()), null, NO_RATING_RANGE);
    }

    @Nested
    class CreateGameInfo {

        private final GameSettings gameSettings = mock();

        @BeforeEach
        void setUp() {
            when(gameSettings.getGameTitle()).thenReturn(TITLE);
            when(gameSettings.getMapFolderName()).thenReturn(MAP_FOLDER_NAME);
            when(gameSettings.getNumSlots()).thenReturn(NUM_SLOTS);
            when(gameSettings.getSimMods()).thenReturn(Map.of());
            when(gameSettings.getTeamPlayerMap()).thenReturn(Map.of());
        }

        /**
         * Looks up players as connected to the game only if they are among {@code connected}.
         */
        private static IntFunction<@Nullable GamePlayer> connected(GamePlayer... connected) {
            return playerId -> Set.of(connected)
                                  .stream()
                                  .filter(player -> player.id() == playerId)
                                  .findFirst()
                                  .orElse(null);
        }

        private GameInfo createGameInfo(GameDetails details, GameHandler.State state,
                                        IntFunction<@Nullable GamePlayer> connectedPlayer) {
            return GameListings.createGameInfo(GAME_ID, details, state, gameSettings, connectedPlayer, HOSTED_AT,
                                               null);
        }

        record StatusCase(
                GameHandler.State state,
                GameStatus expected
        ) {}

        static final List<StatusCase> STATUSES = List.of(new StatusCase(GameHandler.State.INITIALIZING,
                                                                        GameStatus.CLOSED),
                                                         new StatusCase(GameHandler.State.LOBBY, GameStatus.OPEN),
                                                         new StatusCase(GameHandler.State.LIVE, GameStatus.PLAYING),
                                                         new StatusCase(GameHandler.State.ENDED, GameStatus.CLOSED));

        @ParameterizedTest
        @FieldSource("STATUSES")
        void testStatusFollowsState(StatusCase statusCase) {
            GameInfo gameInfo = createGameInfo(publicGame(), statusCase.state(), connected());

            assertEquals(statusCase.expected(), gameInfo.state());
        }

        @Test
        void testListsGameDetailsAndSettings() {
            when(gameSettings.getSimMods()).thenReturn(Map.of("uid", "Mod"));
            when(gameSettings.getTeamPlayerMap()).thenReturn(Map.of(TEAM_1, Set.of(HOST.id())));

            GameInfo gameInfo = createGameInfo(gameDetails(new Visibility.Public(Set.of()), null, ENFORCED_RANGE),
                                               GameHandler.State.LOBBY, connected(HOST));

            assertEquals(new GameInfo(GAME_ID, TITLE, HOST.name(), GameType.PlayerControlled.CUSTOM, NUM_SLOTS, 1,
                                      GameVisibility.PUBLIC, false, GameStatus.OPEN, FAF_MOD.technicalName(),
                                      GLOBAL.technicalName(), Map.of("uid", "Mod"), MAP_FOLDER_NAME, HOSTED_AT,
                                      null, 1000, 2000, true, Map.of(TEAM_1, Set.of(HOST.name())),
                                      Set.of(new GameInfo.Team(TEAM_1, Set.of(HOST.id())))), gameInfo);
        }

        @Test
        void testPrivatePasswordedGame() {
            GameInfo gameInfo = createGameInfo(gameDetails(new Visibility.Private(Set.of()), "password",
                                                           NO_RATING_RANGE), GameHandler.State.LOBBY, connected());

            assertEquals(GameVisibility.PRIVATE, gameInfo.visibility());
            assertTrue(gameInfo.passwordProtected());
        }

        @Test
        void testLaunchedAtInEpochSeconds() {
            GameInfo gameInfo = GameListings.createGameInfo(GAME_ID, publicGame(), GameHandler.State.LIVE,
                                                            gameSettings, connected(), HOSTED_AT, LAUNCHED_AT);

            assertEquals(LAUNCHED_AT.getEpochSecond(), gameInfo.launchedAt());
        }

        @Test
        void testNotLaunchedHasNoLaunchTime() {
            GameInfo gameInfo = GameListings.createGameInfo(GAME_ID, publicGame(), GameHandler.State.INITIALIZING,
                                                            gameSettings, connected(), null, null);

            assertNull(gameInfo.hostedAt());
            assertNull(gameInfo.launchedAt());
        }

        @Test
        void testTeamsOnlyListConnectedPlayers() {
            when(gameSettings.getTeamPlayerMap()).thenReturn(Map.of(TEAM_1, Set.of(HOST.id(), PLAYER.id()),
                                                                    TEAM_2, Set.of(OTHER.id())));

            GameInfo gameInfo = createGameInfo(publicGame(), GameHandler.State.LOBBY, connected(HOST, OTHER));

            assertEquals(Map.of(TEAM_1, Set.of(HOST.name()), TEAM_2, Set.of(OTHER.name())), gameInfo.teamPlayers());
            assertEquals(Set.of(new GameInfo.Team(TEAM_1, Set.of(HOST.id())),
                                new GameInfo.Team(TEAM_2, Set.of(OTHER.id()))), gameInfo.teams());
            assertEquals(2, gameInfo.numPlayers());
        }

        @Test
        void testTeamWithoutConnectedPlayersIsListedEmpty() {
            when(gameSettings.getTeamPlayerMap()).thenReturn(Map.of(TEAM_1, Set.of(PLAYER.id())));

            GameInfo gameInfo = createGameInfo(publicGame(), GameHandler.State.LOBBY, connected());

            assertEquals(Map.of(TEAM_1, Set.of()), gameInfo.teamPlayers());
            assertEquals(Set.of(new GameInfo.Team(TEAM_1, Set.of())), gameInfo.teams());
            assertEquals(0, gameInfo.numPlayers());
        }

        @Test
        void testObserversAreListedButNotCounted() {
            when(gameSettings.getTeamPlayerMap()).thenReturn(Map.of(TEAM_1, Set.of(HOST.id()),
                                                                    OBSERVERS, Set.of(PLAYER.id())));

            GameInfo gameInfo = createGameInfo(publicGame(), GameHandler.State.LOBBY, connected(HOST, PLAYER));

            assertTrue(gameInfo.teams().contains(new GameInfo.Team(OBSERVERS, Set.of(PLAYER.id()))));
            assertEquals(1, gameInfo.numPlayers());
        }
    }

    @Nested
    class CreateFilter {

        /**
         * A rating function that fails the test if the filter needs the player's rating.
         */
        private static final Function<Leaderboard, @Nullable LeaderboardRating> NO_RATING_LOOKUP = _ -> {
            throw new AssertionError("Rating should not be looked up");
        };

        private static final IntPredicate NOBODY_IN_GAME = _ -> false;

        /**
         * A rating function for a player whose rating has no deviation, so their displayed rating is exactly
         * {@code rating}. Fails the test if asked for any leaderboard other than the game's.
         */
        private static Function<Leaderboard, @Nullable LeaderboardRating> rated(double rating) {
            return rated(new LeaderboardRating(GLOBAL.id(), rating, 0));
        }

        private static Function<Leaderboard, @Nullable LeaderboardRating> rated(LeaderboardRating rating) {
            return leaderboard -> {
                assertEquals(GLOBAL, leaderboard);
                return rating;
            };
        }

        private static PlayerGameFilter filter(Visibility visibility, RatingRange ratingRange) {
            return GameListings.createFilter(gameDetails(visibility, null, ratingRange), NOBODY_IN_GAME);
        }

        @Test
        void testOpenPublicGameIsVisibleToAll() {
            assertSame(PlayerGameFilter.VISIBLE_TO_ALL, filter(new Visibility.Public(Set.of()), NO_RATING_RANGE));
        }

        @Test
        void testRangeWithoutBoundsIsVisibleToAll() {
            assertSame(PlayerGameFilter.VISIBLE_TO_ALL,
                       filter(new Visibility.Public(Set.of()), new RatingRange(true, null, null)));
        }

        @Test
        void testUnenforcedRangeIsVisibleToAll() {
            assertSame(PlayerGameFilter.VISIBLE_TO_ALL,
                       filter(new Visibility.Public(Set.of()), new RatingRange(false, 1000, 2000)));
        }

        @Test
        void testPublicGameHiddenFromFoes() {
            PlayerGameFilter filter = filter(new Visibility.Public(Set.of(PLAYER.id())), NO_RATING_RANGE);

            assertFalse(filter.isVisible(PLAYER.id(), NO_RATING_LOOKUP));
            assertTrue(filter.isVisible(OTHER.id(), rated(0)));
        }

        @Test
        void testPrivateGameVisibleOnlyToFriends() {
            PlayerGameFilter filter = filter(new Visibility.Private(Set.of(PLAYER.id())), NO_RATING_RANGE);

            assertTrue(filter.isVisible(PLAYER.id(), rated(0)));
            assertFalse(filter.isVisible(OTHER.id(), NO_RATING_LOOKUP));
        }

        @Test
        void testUnenforcedRangeIgnoredWhenFilteringFoes() {
            PlayerGameFilter filter = filter(new Visibility.Public(Set.of(OTHER.id())),
                                             new RatingRange(false, 1000, 2000));

            assertTrue(filter.isVisible(PLAYER.id(), rated(0)));
        }

        @Test
        void testPlayersInGameAlwaysSeeIt() {
            PlayerGameFilter filter = GameListings.createFilter(
                    gameDetails(new Visibility.Private(Set.of()), null, ENFORCED_RANGE),
                    playerId -> playerId == PLAYER.id());

            assertTrue(filter.isVisible(PLAYER.id(), NO_RATING_LOOKUP));
            assertFalse(filter.isVisible(OTHER.id(), NO_RATING_LOOKUP));
        }

        @Test
        void testMembershipIsCheckedEachTime() {
            Set<Integer> inGame = new HashSet<>();
            PlayerGameFilter filter = GameListings.createFilter(
                    gameDetails(new Visibility.Private(Set.of()), null, NO_RATING_RANGE), inGame::contains);

            assertFalse(filter.isVisible(PLAYER.id(), NO_RATING_LOOKUP));

            inGame.add(PLAYER.id());

            assertTrue(filter.isVisible(PLAYER.id(), NO_RATING_LOOKUP));
        }

        record RatingCase(
                double rating,
                boolean expected
        ) {}

        static final List<RatingCase> RATINGS = List.of(new RatingCase(999, false),
                                                        new RatingCase(1000, true),
                                                        new RatingCase(1500, true),
                                                        new RatingCase(2000, true),
                                                        new RatingCase(2001, false));

        @ParameterizedTest
        @FieldSource("RATINGS")
        void testEnforcedRangeChecksRating(RatingCase ratingCase) {
            PlayerGameFilter filter = filter(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            assertEquals(ratingCase.expected(), filter.isVisible(PLAYER.id(), rated(ratingCase.rating())));
        }

        @Test
        void testEnforcedRangeUsesDisplayedRating() {
            PlayerGameFilter filter = filter(new Visibility.Public(Set.of()), ENFORCED_RANGE);

            assertFalse(filter.isVisible(PLAYER.id(), rated(new LeaderboardRating(GLOBAL.id(), 1500, 200))));
            assertTrue(filter.isVisible(PLAYER.id(), rated(new LeaderboardRating(GLOBAL.id(), 1500, 100))));
        }

        @Test
        void testEnforcedRangeTreatsMissingRatingAsZero() {
            PlayerGameFilter hidden = filter(new Visibility.Public(Set.of()), ENFORCED_RANGE);
            PlayerGameFilter visible = filter(new Visibility.Public(Set.of()), new RatingRange(true, null, 0));

            assertFalse(hidden.isVisible(PLAYER.id(), _ -> null));
            assertTrue(visible.isVisible(PLAYER.id(), _ -> null));
        }

        @Test
        void testEnforcedRangeStillHidesFoes() {
            PlayerGameFilter filter = filter(new Visibility.Public(Set.of(PLAYER.id())), ENFORCED_RANGE);

            assertFalse(filter.isVisible(PLAYER.id(), rated(1500)));
        }

        @Test
        void testEnforcedRangeStillHidesNonFriends() {
            PlayerGameFilter filter = filter(new Visibility.Private(Set.of()), ENFORCED_RANGE);

            assertFalse(filter.isVisible(PLAYER.id(), rated(1500)));
        }
    }
}
