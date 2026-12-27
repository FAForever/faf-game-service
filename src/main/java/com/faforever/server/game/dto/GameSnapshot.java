package com.faforever.server.game.dto;

import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.SimMod;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.dto.stat.GameOperationResult;
import com.faforever.server.message.client.GameOption;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.JsonStatsPayload;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/// Everything needed to recreate a game after the service restarts.
public record GameSnapshot(
        int gameId,
        GameHandlerState state,
        @Nullable
        Instant hostedAt,
        @Nullable
        Instant launchedAt,
        Details details,
        List<Player> players,
        Settings settings,
        Results results,
        List<PeerConnections> peerConnections
) {

    public GameSnapshot {
        players = List.copyOf(players);
        peerConnections = List.copyOf(peerConnections);
    }

    public record Details(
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

        public Details {
            visibilityPlayerIds = Set.copyOf(visibilityPlayerIds);
        }

        public static Details of(GameDetails details) {
            boolean friendsOnly = details.visibility() instanceof Visibility.Private;
            Set<Integer> visibilityPlayerIds = switch (details.visibility()) {
                case Visibility.Public(Set<Integer> foeIds) -> foeIds;
                case Visibility.Private(Set<Integer> friendIds) -> friendIds;
            };
            return new Details(friendsOnly, visibilityPlayerIds, details.password(), details.leaderboard(),
                               details.gameType().type(), details.featuredMod(), details.host(),
                               details.ratingRange());
        }

        public GameDetails toGameDetails() {
            Visibility visibility = friendsOnly ?
                                    new Visibility.Private(visibilityPlayerIds) :
                                    new Visibility.Public(visibilityPlayerIds);
            return new GameDetails(visibility, password, leaderboard, GameType.of(gameType), featuredMod, host,
                                   ratingRange);
        }
    }

    public record Player(
            GamePlayer player,
            long sessionId,
            PlayerConnectionStage stage
    ) {}

    public record Settings(
            String title,
            String mapFolderName,
            int numSlots,
            List<GameOption<?>> options,
            List<SlotOption> slotOptions,
            List<GamePlayer> registeredPlayers,
            List<Mod> simMods
    ) {

        public Settings {
            options = List.copyOf(options);
            slotOptions = List.copyOf(slotOptions);
            registeredPlayers = List.copyOf(registeredPlayers);
            simMods = List.copyOf(simMods);
        }
    }

    public record SlotOption(
            Holder slotHolder,
            com.faforever.server.message.client.dto.SlotOption<?> option
    ) {}

    @JsonTypeInfo(
            use = JsonTypeInfo.Id.NAME,
            include = JsonTypeInfo.As.PROPERTY
    )
    public sealed interface Holder {
        @JsonTypeName("AI")
        record AI(String name) implements Holder {}

        @JsonTypeName("Player")
        record Player(int playerId) implements Holder {}
    }

    public record Mod(
            String uid,
            @Nullable
            String name,
            boolean ranked
    ) {

        public static Mod of(SimMod simMod) {
            return switch (simMod) {
                case SimMod.Vault(String uid, String name, boolean ranked) -> new Mod(uid, name, ranked);
                case SimMod.Unknown(String uid) -> new Mod(uid, null, false);
            };
        }

        public SimMod toSimMod() {
            return name == null ? new SimMod.Unknown(uid) : new SimMod.Vault(uid, name, ranked);
        }
    }

    public record Results(
            long desyncs,
            Set<Integer> desyncReporters,
            List<ReportedOperation> reportedOperations,
            List<ReportedResult> reportedResults,
            List<ReportedStats> reportedStats,
            boolean ratingEnforced
    ) {

        public Results {
            desyncReporters = Set.copyOf(desyncReporters);
            reportedOperations = List.copyOf(reportedOperations);
            reportedResults = List.copyOf(reportedResults);
            reportedStats = List.copyOf(reportedStats);
        }
    }

    public record ReportedResult(
            int army,
            int playerId,
            String outcome,
            int score,
            List<String> metadata
    ) {

        public ReportedResult {
            metadata = List.copyOf(metadata);
        }
    }

    public record ReportedStats(
            String armyName,
            int playerId,
            JsonStatsPayload.ArmyStats armyStats
    ) {}

    public record ReportedOperation(
            int playerId,
            GameOperationResult operationResult
    ) {}

    public record PeerConnections(
            int playerId,
            Set<Integer> establishedPeerIds
    ) {

        public PeerConnections {
            establishedPeerIds = Set.copyOf(establishedPeerIds);
        }
    }
}
