package com.faforever.server.game;

import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.SimMod;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.message.client.dto.GameType;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/// Everything [GameHandler#restore] needs to recreate a game after the service restarts. [GameHandler] fires it as a
/// CDI event, with the game lock held, after every change a restore needs; [GameSnapshotRecorder] observes it.
///
/// [GameSnapshotRecorder] stores it as JSON, and a release must be able to read the snapshots the release before it
/// wrote. Add new components as nullable, and raise [GameSnapshotRecorder#FORMAT_VERSION] for any other change; snapshots
/// in another format are not restored. `GameSnapshotSerializationTest` pins the format.
record GameSnapshot(
        int gameId,
        GameHandler.State state,
        @Nullable
        Instant hostedAt,
        @Nullable
        Instant launchedAt,
        Details details,
        List<Player> players,
        Settings settings,
        Results results
) {

    GameSnapshot {
        players = List.copyOf(players);
    }

    /// The [GameDetails], with the game type as its name and the visibility flattened.
    ///
    /// @param friendsOnly         whether only the host's friends can see the game ([Visibility.Private])
    /// @param visibilityPlayerIds the friends who can see a friends-only game, or the foes who can't see a one
    record Details(
            boolean friendsOnly,
            Set<Integer> visibilityPlayerIds,
            @Nullable
            String password,
            Leaderboard leaderboard,
            String gameType,
            FeaturedMod featuredMod,
            GamePlayer host,
            RatingRange ratingRange
    ) {

        Details {
            visibilityPlayerIds = Set.copyOf(visibilityPlayerIds);
        }

        static Details of(GameDetails details) {
            boolean friendsOnly = details.visibility() instanceof Visibility.Private;
            Set<Integer> visibilityPlayerIds = switch (details.visibility()) {
                case Visibility.Public(Set<Integer> foeIds) -> foeIds;
                case Visibility.Private(Set<Integer> friendIds) -> friendIds;
            };
            return new Details(friendsOnly, visibilityPlayerIds, details.password(), details.leaderboard(),
                               details.gameType().type(), details.featuredMod(), details.host(),
                               details.ratingRange());
        }

        GameDetails toGameDetails() {
            Visibility visibility = friendsOnly ?
                                    new Visibility.Private(visibilityPlayerIds) :
                                    new Visibility.Public(visibilityPlayerIds);
            return new GameDetails(visibility, password, leaderboard, GameType.of(gameType), featuredMod, host,
                                   ratingRange);
        }
    }

    record Player(
            GamePlayer player,
            long sessionId,
            GameHandler.Stage stage
    ) {}

    /// The state of [GameSettings].
    ///
    /// @param options the game options as text, by option key, including the ones this service doesn't know
    record Settings(
            String title,
            String mapFolderName,
            Map<String, String> options,
            List<Slot> slots,
            List<Occupant> occupants,
            List<Mod> simMods
    ) {

        Settings {
            options = Map.copyOf(options);
            slots = List.copyOf(slots);
            occupants = List.copyOf(occupants);
            simMods = List.copyOf(simMods);
        }
    }

    record Slot(
            int slot,
            Holder holder
    ) {}

    /// The slot options set for a player or AI, whether or not it holds a slot.
    record Occupant(
            Holder holder,
            int slot,
            int team,
            int color,
            int army,
            int faction
    ) {}

    /// A [SlotHolder]: a player, an AI, or neither for an empty slot.
    record Holder(
            @Nullable
            Integer playerId,
            @Nullable
            String ai
    ) {

        Holder {
            if (playerId != null && ai != null) {
                throw new IllegalArgumentException("Holder can only be player or ai");
            }
        }

        static Holder of(SlotHolder slotHolder) {
            return switch (slotHolder) {
                case SlotHolder.Player(int playerId) -> new Holder(playerId, null);
                case SlotHolder.AI(String name) -> new Holder(null, name);
                case SlotHolder.Empty _ -> new Holder(null, null);
            };
        }

        SlotHolder toSlotHolder() {
            if (playerId != null) {
                return new SlotHolder.Player(playerId);
            }
            if (ai != null) {
                return new SlotHolder.AI(ai);
            }
            return SlotHolder.Empty.INSTANCE;
        }
    }

    /// A [SimMod]; one without a name is [SimMod.Unknown].
    record Mod(
            String uid,
            @Nullable
            String name,
            boolean ranked
    ) {

        static Mod of(SimMod simMod) {
            return switch (simMod) {
                case SimMod.Vault(String uid, String name, boolean ranked) -> new Mod(uid, name, ranked);
                case SimMod.Unknown(String uid) -> new Mod(uid, null, false);
            };
        }

        SimMod toSimMod() {
            return name == null ? new SimMod.Unknown(uid) : new SimMod.Vault(uid, name, ranked);
        }
    }

    /// The state of [GameResults].
    record Results(
            long desyncs,
            List<ReportedResult> reported
    ) {

        Results {
            reported = List.copyOf(reported);
        }
    }

    /// A result a player reported for an army.
    ///
    /// @param outcome the outcome as the game sends it
    record ReportedResult(
            int army,
            int playerId,
            String outcome,
            int score,
            List<String> metadata
    ) {

        ReportedResult {
            metadata = List.copyOf(metadata);
        }
    }
}
