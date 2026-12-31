package com.faforever.server.game.instance;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.game.dto.FeaturedMod;
import com.faforever.server.game.dto.GameDetails;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.Leaderboard;
import com.faforever.server.game.dto.setting.FAFMap;
import com.faforever.server.game.dto.setting.RatingRange;
import com.faforever.server.game.dto.setting.SimMod;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.setting.Visibility;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameOption;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.OptionValue;
import com.faforever.server.message.client.dto.SlotOption;
import io.quarkus.test.InjectMock;
import io.quarkus.test.component.QuarkusComponentTest;
import io.quarkus.test.component.SkipInject;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.faforever.server.testutil.DtoCreator.slotOption;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;

@QuarkusComponentTest
class GameSettingsTest {

    static final int NUM_SLOTS = 8;
    static final String MAP_FOLDER_NAME = "scmp_001";
    static final int PLAYER_1 = 1;
    static final int PLAYER_2 = 2;
    static final int TEAM_1 = 2;
    static final int TEAM_2 = 3;
    static final int DEFAULT_FACTION = 1;
    static final int OBSERVER_SLOT = -1;
    static final int OBSERVER_ARMY = -1;
    static final GameSetup GAME_SETUP = new GameSetup(1, "created title", "scmp_002",
                                                      new GameDetails(new Visibility.Public(Set.of()), null,
                                                                      new Leaderboard(1, "global"),
                                                                      GameType.PlayerControlled.CUSTOM,
                                                                      new FeaturedMod(1, "faf"),
                                                                      new GamePlayer(PLAYER_1, "host"),
                                                                      new RatingRange(false, null, null)),
                                                      GameSetup.AdditionalDetails.None.INSTANCE);
    static final GameSetup COOP_GAME_SETUP = new GameSetup(1, "created title", "scmp_002",
                                                           new GameDetails(new Visibility.Public(Set.of()), null,
                                                                           new Leaderboard(1, "global"),
                                                                           GameType.PlayerControlled.COOP,
                                                                           new FeaturedMod(2, "coop"),
                                                                           new GamePlayer(PLAYER_1, "host"),
                                                                           new RatingRange(false, null, null)),
                                                           GameSetup.AdditionalDetails.None.INSTANCE);
    static final GameSetup SERVICE_GAME_SETUP = new GameSetup(1, "created title", "scmp_002",
                                                              new GameDetails(new Visibility.Public(Set.of()), null,
                                                                              new Leaderboard(2, "ladder_1v1"),
                                                                              new GameType.ServiceControlled(
                                                                                      "matchmaker"),
                                                                              new FeaturedMod(1, "faf"),
                                                                              new GamePlayer(PLAYER_1, "host"),
                                                                              new RatingRange(false, null, null)),
                                                              GameSetup.AdditionalDetails.None.INSTANCE);

    @Inject
    Instance<GameSettings> gameSettingsInstance;
    @InjectMock
    GameSettingsRepository gameSettingsRepository;

    private GameSettings gameSettings;

    /// Sets up a fully valid ranked 1v1 on a ranked map. Tests can apply further settings on top of this state to
    /// check a single deviation from a valid game.
    @BeforeEach
    void setUp() {
        gameSettings = gameSettingsInstance.get();
        when(gameSettingsRepository.findMap(MAP_FOLDER_NAME)).thenReturn(new FAFMap.Vault(1, true));

        apply(validGameSettings());
    }

    @Test
    void testStartsWithTitleAndMapGameWasCreatedWith() {
        GameSettings newGameSettings = gameSettingsInstance.get();

        assertThat(newGameSettings.getGameTitle(), is("created title"));
        assertThat(newGameSettings.getMapFolderName(), is("scmp_002"));
    }

    @Test
    void testCreatedTitleIsStrippedAndTruncated() {
        String longTitle = "x".repeat(GameSettings.MAX_TITLE_LENGTH + 10);
        GameSettings newGameSettings = new GameSettings(gameSettingsRepository,
                                                        new GameSetup(1, "  " + longTitle + "  ", "scmp_002",
                                                                      GAME_SETUP.details(),
                                                                      GameSetup.AdditionalDetails.None.INSTANCE));

        assertThat(newGameSettings.getGameTitle(), is("x".repeat(GameSettings.MAX_TITLE_LENGTH)));
    }

    @Test
    void testTitleOptionIsStrippedAndTruncated() {
        String longTitle = "y".repeat(GameSettings.MAX_TITLE_LENGTH + 10);

        apply(new GameOption.Title(" " + longTitle));

        assertThat(gameSettings.getGameTitle(), is("y".repeat(GameSettings.MAX_TITLE_LENGTH)));
        assertThat(gameSettings.computeLaunchStats().title(), is("y".repeat(GameSettings.MAX_TITLE_LENGTH)));
    }

    static final List<String> INVALID_TITLES = List.of("", "   ", "Spiel für alle");

    @ParameterizedTest
    @FieldSource("INVALID_TITLES")
    void testInvalidTitleOptionIsIgnored(@SkipInject String title) {
        apply(new GameOption.Title(title));

        assertThat(gameSettings.getGameTitle(), is("Test Game"));
    }

    static final List<String> VALID_SCENARIO_FILES = List.of(
            "/maps/gap of rohan.v0001/gap of rohan_scenario.lua",
            "/MAPS/gap of rohan.v0001/gap of rohan_scenario.lua");

    @ParameterizedTest
    @FieldSource("VALID_SCENARIO_FILES")
    void testScenarioFileSetsMapFolderName(@SkipInject String scenarioFile) {
        apply(new GameOption.ScenarioFile(scenarioFile));

        assertThat(gameSettings.getMapFolderName(), is("gap of rohan.v0001"));
    }

    @Test
    void testScenarioFileSetsMapFolderNameEscapedCharacters() {
        apply(new GameOption.ScenarioFile("/maps\neroxis_map_generator\neroxis_map_generator.lua"));

        assertThat(gameSettings.getMapFolderName(), is("neroxis_map_generator"));

        apply(new GameOption.ScenarioFile("/maps\twin rivers\twin rivers.lua"));

        assertThat(gameSettings.getMapFolderName(), is("twin rivers"));
    }

    static final List<String> INVALID_SCENARIO_FILES = List.of(
            "/maps/../evil_scenario.lua",
            "/maps\\..\\evil_scenario.lua",
            "/maps/..\\..\\evil/evil_scenario.lua",
            "/maps\\a\\b\\b_scenario.lua",
            "/maps/a/b/b_scenario.lua",
            "/maps/scmp_002",
            "maps/scmp_002/scmp_002_scenario.lua",
            "/mods/scmp_002/scmp_002_scenario.lua",
            "/maps//_scenario.lua",
            "/maps/scmp_002?query/scmp_002_scenario.lua",
            "");

    @ParameterizedTest
    @FieldSource("INVALID_SCENARIO_FILES")
    void testInvalidScenarioFileIsIgnored(@SkipInject String scenarioFile) {
        apply(new GameOption.ScenarioFile(scenarioFile));

        assertThat(gameSettings.getMapFolderName(), is(MAP_FOLDER_NAME));
    }

    @Test
    void testLaunchStatsHaveSimModUids() {
        when(gameSettingsRepository.findMod("uid-1")).thenReturn(new SimMod.Vault("uid-1", "Mod", true));
        when(gameSettingsRepository.findMod("uid-2")).thenReturn(new SimMod.Unknown("uid-2"));

        apply(new GPGMessage.GameMods.Uids(List.of("uid-1", "uid-2")));

        assertThat(gameSettings.computeLaunchStats().simModUids(), is(Set.of("uid-1", "uid-2")));
    }

    private static List<GPGMessage.Client.GameSetting> validGameSettings() {
        List<GPGMessage.Client.GameSetting> settings = new ArrayList<>(List.of(
                new GameOption.Slots(NUM_SLOTS),
                new GameOption.Title("Test Game"),
                new GameOption.ScenarioFile("/maps/" + MAP_FOLDER_NAME + "/" + MAP_FOLDER_NAME + "_scenario.lua"),
                new GameOption.Victory(GameOption.Victory.Known.DEMORALIZATION),
                new GameOption.Share(GameOption.Share.Known.FULL_SHARE),
                new GameOption.Unranked(GameOption.TrueFalse.FALSE),
                new GameOption.TeamLock(GameOption.TeamLock.Known.LOCKED),
                new GameOption.GameSpeed(GameOption.GameSpeed.Known.NORMAL),
                new GameOption.PrebuiltUnits(GameOption.TrueFalse.FALSE),
                new GameOption.CheatsEnabled(GameOption.TrueFalse.FALSE),
                new GameOption.FogOfWar(GameOption.FogOfWar.Known.EXPLORED),
                new GameOption.NoRushOption(GameOption.NoRushOption.Off.INSTANCE),
                new GameOption.RestrictedCategories(GameOption.TrueFalse.FALSE),
                new GameOption.AIReplacement(GameOption.TrueFalse.FALSE)));
        settings.addAll(playerOptions(PLAYER_1, 1, TEAM_1));
        settings.addAll(playerOptions(PLAYER_2, 2, TEAM_2));
        return settings;
    }

    private void apply(GPGMessage.Client.GameSetting... settings) {
        apply(List.of(settings));
    }

    private void apply(List<? extends GPGMessage.Client.GameSetting> settings) {
        applyTo(gameSettings, settings);
    }

    /// Applies the settings, first registering each player given a slot option, as the game registers a player when it
    /// launches them.
    private static void applyTo(GameSettings target, List<? extends GPGMessage.Client.GameSetting> settings) {
        settings.forEach(setting -> {
            if (setting instanceof GPGMessage.PlayerOption(int playerId, _) &&
                !target.getRegisteredPlayerMap().containsKey(playerId)) {
                target.registerPlayer(player(playerId));
            }
            target.processGameSetting(setting);
        });
    }

    private static GamePlayer player(int playerId) {
        return switch (playerId) {
            case PLAYER_1 -> HOST_PLAYER;
            case PLAYER_2 -> OTHER_PLAYER;
            default -> new GamePlayer(playerId, "player" + playerId);
        };
    }

    private GameValidity computeValidity() {
        return gameSettings.computeLaunchStats().validity();
    }

    /// Creates the slot options for a player, using the slot as the army and color and [#DEFAULT_FACTION] as the
    /// faction.
    private static List<GPGMessage.Client.GameSetting> playerOptions(int playerId, int slot, int team) {
        return playerOptions(playerId, slot, team, slot, DEFAULT_FACTION, slot);
    }

    private static List<GPGMessage.Client.GameSetting> playerOptions(int playerId, int slot, int team, int army,
                                                                     int faction, int color) {
        return List.of(new GPGMessage.PlayerOption(playerId, new SlotOption.StartSpot(slot)),
                       new GPGMessage.PlayerOption(playerId, new SlotOption.Team(team)),
                       new GPGMessage.PlayerOption(playerId, new SlotOption.Army(army)),
                       new GPGMessage.PlayerOption(playerId, new SlotOption.Faction(faction)),
                       new GPGMessage.PlayerOption(playerId, new SlotOption.Color(color)));
    }

    /// Creates the slot options for an observer, who has a negative slot and army and no faction or color.
    private static List<GPGMessage.Client.GameSetting> observerOptions(int playerId) {
        return List.of(new GPGMessage.PlayerOption(playerId, new SlotOption.StartSpot(OBSERVER_SLOT)),
                       new GPGMessage.PlayerOption(playerId, new SlotOption.Army(OBSERVER_ARMY)));
    }

    /// Creates the slot options for an AI, using the slot as the army and color and [#DEFAULT_FACTION] as the
    /// faction.
    private static List<GPGMessage.Client.GameSetting> aiOptions(String aiName, int slot, int team) {
        return aiOptions(aiName, slot, team, slot, DEFAULT_FACTION, slot);
    }

    private static List<GPGMessage.Client.GameSetting> aiOptions(String aiName, int slot, int team, int army,
                                                                 int faction, int color) {
        return List.of(new GPGMessage.AIOption(aiName, new SlotOption.StartSpot(slot)),
                       new GPGMessage.AIOption(aiName, new SlotOption.Team(team)),
                       new GPGMessage.AIOption(aiName, new SlotOption.Army(army)),
                       new GPGMessage.AIOption(aiName, new SlotOption.Faction(faction)),
                       new GPGMessage.AIOption(aiName, new SlotOption.Color(color)));
    }

    /// Creates the stats expected for a slot holder created with [#playerOptions(int, int, int)] or
    /// [#aiOptions(String, int, int)].
    private static GamePlayerStats expectedStats(SlotHolder.Occupied slotHolder, int slot, int team) {
        return new GamePlayerStats(slotHolder, DEFAULT_FACTION, slot, team, slot, slot);
    }

    @Test
    void defaultStateIsValid() {
        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    /// The game only sends `RestrictedCategories` once the host restricts a unit category.
    @Test
    void gameWithoutRestrictedCategoriesIsValid() {
        GameSettings settings = gameSettingsInstance.get();

        applyTo(settings, validGameSettings().stream()
                                             .filter(setting -> !(setting instanceof GameOption.RestrictedCategories))
                                             .toList());

        assertThat(validityOf(settings), is(GameValidity.VALID));
    }

    record OptionCase(
            GameOption<?> option,
            GameValidity expected
    ) {}

    static final List<OptionCase> INVALID_OPTIONS = List.of(
            new OptionCase(new GameOption.AIReplacement(GameOption.TrueFalse.TRUE), GameValidity.HAS_AI_PLAYERS),
            new OptionCase(new GameOption.AIReplacement(new GameOption.Unknown("maybe")), GameValidity.HAS_AI_PLAYERS),
            new OptionCase(new GameOption.FogOfWar(GameOption.FogOfWar.Known.NONE), GameValidity.NO_FOG_OF_WAR),
            new OptionCase(new GameOption.CheatsEnabled(GameOption.TrueFalse.TRUE), GameValidity.CHEATS_ENABLED),
            new OptionCase(new GameOption.GameSpeed(GameOption.GameSpeed.Known.FAST), GameValidity.CHEATS_ENABLED),
            new OptionCase(new GameOption.GameSpeed(GameOption.GameSpeed.Known.ADJUSTABLE),
                           GameValidity.CHEATS_ENABLED),
            new OptionCase(new GameOption.PrebuiltUnits(GameOption.TrueFalse.TRUE), GameValidity.PREBUILT_ENABLED),
            new OptionCase(new GameOption.NoRushOption(new GameOption.NoRushOption.On(5)),
                           GameValidity.NORUSH_ENABLED),
            new OptionCase(new GameOption.RestrictedCategories(GameOption.TrueFalse.TRUE),
                           GameValidity.BAD_UNIT_RESTRICTIONS),
            new OptionCase(new GameOption.TeamLock(GameOption.TeamLock.Known.UNLOCKED), GameValidity.UNLOCKED_TEAMS),
            new OptionCase(new GameOption.Unranked(GameOption.TrueFalse.TRUE), GameValidity.HOST_SET_UNRANKED),
            new OptionCase(new GameOption.Victory(GameOption.Victory.Known.DOMINATION),
                           GameValidity.WRONG_VICTORY_CONDITION),
            new OptionCase(new GameOption.Victory(GameOption.Victory.Known.ERADICATION),
                           GameValidity.WRONG_VICTORY_CONDITION),
            new OptionCase(new GameOption.Victory(GameOption.Victory.Known.SANDBOX),
                           GameValidity.WRONG_VICTORY_CONDITION),
            new OptionCase(new GameOption.Share(GameOption.Share.Known.TRANSFER_TO_KILLER),
                           GameValidity.WRONG_VICTORY_CONDITION),
            new OptionCase(new GameOption.Share(GameOption.Share.Known.DEFECTORS),
                           GameValidity.WRONG_VICTORY_CONDITION),
            new OptionCase(new GameOption.Share(GameOption.Share.Known.CIVILIAN_DESERT),
                           GameValidity.WRONG_VICTORY_CONDITION));

    /// The coop options only decide the validity of coop games.
    static final List<OptionCase> VALID_OPTIONS = List.of(
            new OptionCase(new GameOption.Victory(GameOption.Victory.Known.DECAPITATION), GameValidity.VALID),
            new OptionCase(new GameOption.Share(GameOption.Share.Known.SHARE_UNTIL_DEATH), GameValidity.VALID),
            new OptionCase(new GameOption.Share(GameOption.Share.Known.PARTIAL_SHARE), GameValidity.VALID),
            new OptionCase(new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.RANDOM), GameValidity.VALID),
            new OptionCase(new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.BALANCED_FLEX_REVEAL),
                           GameValidity.VALID),
            new OptionCase(new GameOption.RevealCivilians(GameOption.TrueFalse.TRUE), GameValidity.VALID),
            new OptionCase(new GameOption.Difficulty(GameOption.Difficulty.Known.EASY), GameValidity.VALID),
            new OptionCase(new GameOption.Expansion(GameOption.TrueFalse.FALSE), GameValidity.VALID));

    @ParameterizedTest
    @FieldSource({"INVALID_OPTIONS", "VALID_OPTIONS"})
    void singleOptionChangeComputesValidity(@SkipInject OptionCase optionCase) {
        apply(optionCase.option());

        assertThat(computeValidity(), is(optionCase.expected()));
    }

    private GameSettings restoredFromSnapshot() {
        GameSettings restored = gameSettingsInstance.get();
        restored.restore(gameSettings.snapshot());
        return restored;
    }

    /// The registered players, slot options, mods and options come from concurrent maps and sets, so their order is
    /// not part of the snapshot.
    private static void assertSameSnapshot(GameSnapshot.Settings actual, GameSnapshot.Settings expected) {
        assertThat(Set.copyOf(actual.registeredPlayers()), is(Set.copyOf(expected.registeredPlayers())));
        assertThat(Set.copyOf(actual.simMods()), is(Set.copyOf(expected.simMods())));
        assertThat(Set.copyOf(actual.slotOptions()), is(Set.copyOf(expected.slotOptions())));
        //noinspection NullableProblems
        assertThat(Set.copyOf(actual.options()), is(Set.copyOf(expected.options())));
        assertThat(actual.title(), is(expected.title()));
        assertThat(actual.mapFolderName(), is(expected.mapFolderName()));
        assertThat(actual.numSlots(), is(expected.numSlots()));
    }

    @Test
    void testRestoreFromSnapshot() {
        apply(aiOptions("AI: Rufus", 3, TEAM_2));
        when(gameSettingsRepository.findMod("mod-uid")).thenReturn(new SimMod.Vault("mod-uid", "Mod", true));
        when(gameSettingsRepository.findMod("other-uid")).thenReturn(new SimMod.Unknown("other-uid"));
        apply(new GPGMessage.GameMods.Uids(List.of("mod-uid", "other-uid")));

        GameSettings restored = restoredFromSnapshot();

        assertSameSnapshot(restored.snapshot(), gameSettings.snapshot());
        assertThat(restored.getGameTitle(), is("Test Game"));
        assertThat(restored.getMapFolderName(), is(MAP_FOLDER_NAME));
        assertThat(restored.getNumSlots(), is(NUM_SLOTS));
        assertThat(restored.getSimMods(), is(Map.of("mod-uid", "Mod", "other-uid", "Unknown Sim Mod")));
        assertThat(restored.getTeamPlayerMap(), is(gameSettings.getTeamPlayerMap()));
        assertThat(restored.computeLaunchStats(), is(gameSettings.computeLaunchStats()));
    }

    @Test
    void slotOptionsAreRecordedPerSlotHolder() {
        apply(aiOptions("AI: Rufus", 3, TEAM_2, 4, 2, 5));

        List<GameSnapshot.SlotOption> slotOptions = gameSettings.snapshot().slotOptions();

        assertThat(Set.copyOf(slotOptions), is(Set.of(
                slotOption(PLAYER_1, new SlotOption.StartSpot(1)), slotOption(PLAYER_1, new SlotOption.Team(2)),
                slotOption(PLAYER_1, new SlotOption.Army(1)), slotOption(PLAYER_1, new SlotOption.Color(1)),
                slotOption(PLAYER_1, new SlotOption.Faction(1)),
                slotOption(PLAYER_2, new SlotOption.StartSpot(2)), slotOption(PLAYER_2, new SlotOption.Team(3)),
                slotOption(PLAYER_2, new SlotOption.Army(2)), slotOption(PLAYER_2, new SlotOption.Color(2)),
                slotOption(PLAYER_2, new SlotOption.Faction(1)),
                slotOption("AI: Rufus", new SlotOption.StartSpot(3)),
                slotOption("AI: Rufus", new SlotOption.Team(3)),
                slotOption("AI: Rufus", new SlotOption.Army(4)), slotOption("AI: Rufus", new SlotOption.Color(5)),
                slotOption("AI: Rufus", new SlotOption.Faction(2)))));
    }

    private static GameSnapshot.SlotOption readyOption(String value) {
        return slotOption(PLAYER_1, new SlotOption.Other("Ready", new OptionValue.Str(value)));
    }

    @Test
    void unknownSlotOptionsAreRecordedWithTheirLatestValue() {
        apply(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Other("Ready", new OptionValue.Str("false"))),
              new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Other("Ready", new OptionValue.Str("true"))));

        List<GameSnapshot.SlotOption> slotOptions = gameSettings.snapshot().slotOptions();

        assertThat(slotOptions, hasItem(readyOption("true")));
        assertThat(slotOptions.contains(readyOption("false")), is(false));
    }

    @Test
    void clearedAiIsNotRecordedInSnapshot() {
        apply(aiOptions("AI: Rufus", 3, TEAM_2));
        apply(new GPGMessage.ClearSlot(3));

        assertThat(gameSettings.snapshot().slotOptions().stream()
                               .anyMatch(slotOption -> slotOption.slotHolder() instanceof GameSnapshot.Holder.AI),
                   is(false));
    }

    @Test
    void testRestoreKeepsTeams() {
        apply(playerOptions(3, 3, TEAM_1));

        GameSettings restored = restoredFromSnapshot();

        assertThat(restored.getTeamPlayerMap(),
                   is(Map.of(TEAM_1, Set.of(PLAYER_1, 3), TEAM_2, Set.of(PLAYER_2))));
        assertThat(restored.computeLaunchStats().validity(), is(GameValidity.UNEVEN_TEAMS_NOT_RANKED));
    }

    @Test
    void testRestoreKeepsUnknownSlotOptions() {
        apply(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Other("Ready", new OptionValue.Str("true"))));

        GameSettings restored = restoredFromSnapshot();

        assertThat(restored.snapshot().slotOptions(), hasItem(readyOption("true")));
    }

    @Test
    void testRestoreKeepsAiSlotHolders() {
        apply(aiOptions("AI: Rufus", 3, TEAM_2, 4, 2, 5));

        GameSettings restored = restoredFromSnapshot();

        assertThat(restored.computeLaunchStats().playerStats(),
                   hasItem(new GamePlayerStats(new SlotHolder.AI("AI: Rufus"), 2, 5, TEAM_2, 4, 3)));
    }

    @Test
    void testRestoreReplacesSlotOptions() {
        GameSettings restored = gameSettingsInstance.get();
        aiOptions("AI: Stale", 3, TEAM_2).forEach(restored::processGameSetting);

        restored.restore(gameSettings.snapshot());

        assertSameSnapshot(restored.snapshot(), gameSettings.snapshot());
    }

    static final GamePlayer HOST_PLAYER = new GamePlayer(PLAYER_1, "host");
    static final GamePlayer OTHER_PLAYER = new GamePlayer(PLAYER_2, "other");

    @Test
    void noPlayersAreRegisteredByDefault() {
        GameSettings newGameSettings = gameSettingsInstance.get();

        assertThat(newGameSettings.getRegisteredPlayerMap(), is(Map.of()));
        assertThat(newGameSettings.snapshot().registeredPlayers(), is(List.of()));
    }

    @Test
    void registeredPlayersAreRecordedInSnapshot() {
        gameSettings.registerPlayer(HOST_PLAYER);
        gameSettings.registerPlayer(OTHER_PLAYER);

        assertThat(gameSettings.getRegisteredPlayerMap(), is(Map.of(PLAYER_1, HOST_PLAYER, PLAYER_2, OTHER_PLAYER)));
        assertThat(Set.copyOf(gameSettings.snapshot().registeredPlayers()), is(Set.of(HOST_PLAYER, OTHER_PLAYER)));
    }

    @Test
    void registeringAPlayerAgainReplacesThem() {
        GamePlayer renamed = new GamePlayer(PLAYER_1, "renamed");
        gameSettings.registerPlayer(HOST_PLAYER);

        gameSettings.registerPlayer(renamed);

        assertThat(gameSettings.getRegisteredPlayerMap(), is(Map.of(PLAYER_1, renamed, PLAYER_2, OTHER_PLAYER)));
    }

    @Test
    void removedPlayerIsNoLongerRegistered() {
        gameSettings.registerPlayer(HOST_PLAYER);
        gameSettings.registerPlayer(OTHER_PLAYER);

        gameSettings.removePlayer(PLAYER_2);

        assertThat(gameSettings.getRegisteredPlayerMap(), is(Map.of(PLAYER_1, HOST_PLAYER)));
        assertThat(gameSettings.snapshot().registeredPlayers(), is(List.of(HOST_PLAYER)));
    }

    @Test
    void testRestoreKeepsRegisteredPlayers() {
        gameSettings.registerPlayer(HOST_PLAYER);
        gameSettings.registerPlayer(OTHER_PLAYER);

        GameSettings restored = restoredFromSnapshot();

        assertThat(restored.getRegisteredPlayerMap(), is(Map.of(PLAYER_1, HOST_PLAYER, PLAYER_2, OTHER_PLAYER)));
    }

    @Test
    void testRestoreReplacesRegisteredPlayers() {
        gameSettings.registerPlayer(HOST_PLAYER);
        GameSettings restored = gameSettingsInstance.get();
        restored.registerPlayer(new GamePlayer(3, "stale"));

        restored.restore(gameSettings.snapshot());

        assertThat(restored.getRegisteredPlayerMap(), is(Map.of(PLAYER_1, HOST_PLAYER, PLAYER_2, OTHER_PLAYER)));
    }

    @Test
    void testUnknownGameOptionsAreKeptWithTheirLatestValue() {
        apply(new GameOption.Other("Timeouts", new OptionValue.Int(3)),
              new GameOption.Other("Score", new OptionValue.Str("yes")),
              new GameOption.Other("Score", new OptionValue.Str("no")));

        List<GameOption<?>> options = gameSettings.snapshot().options();
        assertThat(options, hasItem(new GameOption.Other("Score", new OptionValue.Str("no"))));
        assertThat(options, hasItem(new GameOption.Other("Timeouts", new OptionValue.Int(3))));
    }

    @Test
    void testRestoreKeepsUnknownGameOptions() {
        apply(new GameOption.Other("Timeouts", new OptionValue.Int(3)),
              new GameOption.Other("Score", new OptionValue.Str("no")));

        GameSettings restored = restoredFromSnapshot();

        assertSameSnapshot(restored.snapshot(), gameSettings.snapshot());
    }

    @Test
    void testRestoreReplacesUnknownGameOptions() {
        GameSettings restored = gameSettingsInstance.get();
        restored.processGameSetting(new GameOption.Other("Stale", new OptionValue.Str("value")));

        restored.restore(gameSettings.snapshot());

        assertThat(
                restored.snapshot().options().stream().anyMatch(keyValue -> keyValue.key().equalsIgnoreCase("stale")),
                is(false));
    }

    @Test
    void testRestoreFromSnapshotOfNewGame() {
        GameSettings newGameSettings = gameSettingsInstance.get();
        GameSettings restored = gameSettingsInstance.get();

        restored.restore(newGameSettings.snapshot());

        assertSameSnapshot(restored.snapshot(), newGameSettings.snapshot());
        assertThat(restored.getNumSlots(), is(0));
    }

    @Test
    void numSlotsIsRecordedInSnapshot() {
        assertThat(gameSettings.snapshot().numSlots(), is(NUM_SLOTS));
    }

    /// The title, map and number of slots have their own snapshot components.
    @Test
    void titleMapAndSlotsAreNotRecordedAsOptions() {
        Set<String> keys = gameSettings.snapshot()
                                       .options()
                                       .stream()
                                       .map(GameOption::key)
                                       .collect(Collectors.toSet());

        assertThat(keys, not(hasItem(GameOption.Title.KEY)));
        assertThat(keys, not(hasItem(GameOption.ScenarioFile.KEY)));
        assertThat(keys, not(hasItem(GameOption.Slots.KEY)));
    }

    @Test
    void testRestoreRemovesStartSpotsOutsideRecordedSlots() {
        GameSnapshot.Settings snapshot = gameSettings.snapshot();
        GameSnapshot.Settings oneSlot = new GameSnapshot.Settings(snapshot.title(), snapshot.mapFolderName(), 1,
                                                                  snapshot.options(), snapshot.slotOptions(),
                                                                  snapshot.registeredPlayers(), snapshot.simMods());
        GameSettings restored = gameSettingsInstance.get();

        restored.restore(oneSlot);

        assertThat(restored.getNumSlots(), is(1));
        assertThat(restored.computeLaunchStats().playerStats(),
                   is(Set.of(expectedStats(new SlotHolder.Player(PLAYER_1), 1, TEAM_1))));
    }

    @Test
    void testRestoreReplacesKnownGameOptions() {
        GameSettings restored = gameSettingsInstance.get();
        restored.processGameSetting(new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.RANDOM));

        restored.restore(gameSettings.snapshot());

        assertSameSnapshot(restored.snapshot(), gameSettings.snapshot());
    }

    @Test
    void unknownGameOptionKeysAreCaseInsensitive() {
        apply(new GameOption.Other("Score", new OptionValue.Str("yes")),
              new GameOption.Other("score", new OptionValue.Str("no")));

        List<GameOption<?>> scoreOptions = gameSettings.snapshot()
                                                       .options()
                                                       .stream()
                                                       .filter(option -> option.key().equalsIgnoreCase("score"))
                                                       .toList();
        assertThat(scoreOptions, is(List.of(new GameOption.Other("score", new OptionValue.Str("no")))));
    }

    @Test
    void unknownSlotOptionKeysAreCaseInsensitive() {
        apply(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Other("Ready", new OptionValue.Str("false"))),
              new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Other("ready", new OptionValue.Str("true"))));

        List<GameSnapshot.SlotOption> readyOptions = gameSettings.snapshot()
                                                                 .slotOptions()
                                                                 .stream()
                                                                 .filter(slotOption -> slotOption.option()
                                                                                                 .key()
                                                                                                 .equalsIgnoreCase(
                                                                                                         "ready"))
                                                                 .toList();
        assertThat(readyOptions, is(List.of(
                new GameSnapshot.SlotOption(new GameSnapshot.Holder.Player(PLAYER_1),
                                            new SlotOption.Other("ready", new OptionValue.Str("true"))))));
    }

    static final List<Class<?>> VICTORY_CONDITION_OPTIONS = List.of(GameOption.Victory.class, GameOption.Share.class);

    /// The game's lobby always sends these options, but a game without them is not ranked.
    @ParameterizedTest
    @FieldSource("VICTORY_CONDITION_OPTIONS")
    void missingVictoryConditionOptionIsWrongVictoryCondition(@SkipInject Class<?> missingOption) {
        GameSettings withoutOption = gameSettingsInstance.get();
        applyTo(withoutOption, validGameSettings().stream().filter(setting -> !missingOption.isInstance(setting))
                                                  .toList());

        assertThat(withoutOption.computeLaunchStats().validity(), is(GameValidity.WRONG_VICTORY_CONDITION));
    }

    @ParameterizedTest
    @FieldSource({"INVALID_OPTIONS", "VALID_OPTIONS"})
    void testRestoreKeepsOptionValue(@SkipInject OptionCase optionCase) {
        apply(optionCase.option());

        GameSettings restored = restoredFromSnapshot();

        assertSameSnapshot(restored.snapshot(), gameSettings.snapshot());
        assertThat(restored.computeLaunchStats().validity(), is(optionCase.expected()));
    }

    private static List<GameOption<?>> validCoopOptions() {
        return List.of(new GameOption.Victory(GameOption.Victory.Known.SANDBOX),
                       new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.FIXED),
                       new GameOption.RevealCivilians(GameOption.TrueFalse.FALSE),
                       new GameOption.Difficulty(GameOption.Difficulty.Known.HARD),
                       new GameOption.Expansion(GameOption.TrueFalse.TRUE));
    }

    /// Creates the settings of a coop game with the valid game settings and the coop options a ranked coop game
    /// needs, followed by `settings`.
    private GameSettings coopGameSettings(GPGMessage.Client.GameSetting... settings) {
        GameSettings coopSettings = new GameSettings(gameSettingsRepository, COOP_GAME_SETUP);
        applyTo(coopSettings, validGameSettings());
        applyTo(coopSettings, validCoopOptions());
        applyTo(coopSettings, List.of(settings));
        return coopSettings;
    }

    @Test
    void coopDefaultStateIsCoopNotRanked() {
        assertThat(coopGameSettings().computeLaunchStats().validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    @Test
    void coopWithoutCoopOptionsIsWrongVictoryCondition() {
        GameSettings coopSettings = new GameSettings(gameSettingsRepository, COOP_GAME_SETUP);
        applyTo(coopSettings, validGameSettings());

        assertThat(coopSettings.computeLaunchStats().validity(), is(GameValidity.WRONG_VICTORY_CONDITION));
    }

    static final List<OptionCase> COOP_OPTIONS = List.of(
            new OptionCase(new GameOption.Victory(GameOption.Victory.Known.DEMORALIZATION),
                           GameValidity.WRONG_VICTORY_CONDITION),
            new OptionCase(new GameOption.Victory(GameOption.Victory.Known.DECAPITATION),
                           GameValidity.WRONG_VICTORY_CONDITION),
            new OptionCase(new GameOption.Victory(new GameOption.Unknown("custom")),
                           GameValidity.WRONG_VICTORY_CONDITION),
            new OptionCase(new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.RANDOM), GameValidity.SPAWN_NOT_FIXED),
            new OptionCase(new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.BALANCED_FLEX_REVEAL),
                           GameValidity.SPAWN_NOT_FIXED),
            new OptionCase(new GameOption.TeamSpawn(new GameOption.Unknown("equal")), GameValidity.SPAWN_NOT_FIXED),
            new OptionCase(new GameOption.RevealCivilians(GameOption.TrueFalse.TRUE),
                           GameValidity.CIVILIANS_REVEALED),
            new OptionCase(new GameOption.RevealCivilians(new GameOption.Unknown("maybe")),
                           GameValidity.CIVILIANS_REVEALED),
            new OptionCase(new GameOption.Difficulty(GameOption.Difficulty.Known.EASY), GameValidity.WRONG_DIFFICULTY),
            new OptionCase(new GameOption.Difficulty(GameOption.Difficulty.Known.NORMAL),
                           GameValidity.WRONG_DIFFICULTY),
            new OptionCase(new GameOption.Difficulty(new GameOption.Unknown("4")), GameValidity.WRONG_DIFFICULTY),
            new OptionCase(new GameOption.Expansion(GameOption.TrueFalse.FALSE), GameValidity.EXPANSION_DISABLED),
            new OptionCase(new GameOption.Expansion(new GameOption.Unknown("maybe")),
                           GameValidity.EXPANSION_DISABLED),
            // the checks shared with other games still apply to coop
            new OptionCase(new GameOption.CheatsEnabled(GameOption.TrueFalse.TRUE), GameValidity.CHEATS_ENABLED),
            new OptionCase(new GameOption.AIReplacement(GameOption.TrueFalse.TRUE), GameValidity.HAS_AI_PLAYERS),
            new OptionCase(new GameOption.Unranked(GameOption.TrueFalse.TRUE), GameValidity.HOST_SET_UNRANKED),
            new OptionCase(new GameOption.FogOfWar(GameOption.FogOfWar.Known.NONE), GameValidity.NO_FOG_OF_WAR),
            new OptionCase(new GameOption.GameSpeed(GameOption.GameSpeed.Known.FAST), GameValidity.CHEATS_ENABLED),
            new OptionCase(new GameOption.PrebuiltUnits(GameOption.TrueFalse.TRUE), GameValidity.PREBUILT_ENABLED),
            new OptionCase(new GameOption.TeamLock(GameOption.TeamLock.Known.UNLOCKED), GameValidity.UNLOCKED_TEAMS),
            // the share condition, no rush and unit restrictions only matter for custom games
            new OptionCase(new GameOption.Share(GameOption.Share.Known.TRANSFER_TO_KILLER),
                           GameValidity.COOP_NOT_RANKED),
            new OptionCase(new GameOption.NoRushOption(new GameOption.NoRushOption.On(5)),
                           GameValidity.COOP_NOT_RANKED),
            new OptionCase(new GameOption.RestrictedCategories(GameOption.TrueFalse.TRUE),
                           GameValidity.COOP_NOT_RANKED));

    @ParameterizedTest
    @FieldSource("COOP_OPTIONS")
    void coopSingleOptionChangeComputesValidity(@SkipInject OptionCase optionCase) {
        GameSettings coopSettings = coopGameSettings(optionCase.option());

        assertThat(coopSettings.computeLaunchStats().validity(), is(optionCase.expected()));
    }

    @ParameterizedTest
    @FieldSource("COOP_OPTIONS")
    void testRestoreKeepsCoopOptionValue(@SkipInject OptionCase optionCase) {
        GameSettings coopSettings = coopGameSettings(optionCase.option());
        GameSettings restored = new GameSettings(gameSettingsRepository, COOP_GAME_SETUP);

        restored.restore(coopSettings.snapshot());

        assertSameSnapshot(restored.snapshot(), coopSettings.snapshot());
        assertThat(restored.computeLaunchStats().validity(), is(optionCase.expected()));
    }

    @Test
    void testRestoreFromCoopSnapshot() {
        GameSettings coopSettings = coopGameSettings();
        GameSettings restored = new GameSettings(gameSettingsRepository, COOP_GAME_SETUP);

        restored.restore(coopSettings.snapshot());

        assertSameSnapshot(restored.snapshot(), coopSettings.snapshot());
        assertThat(restored.computeLaunchStats(), is(coopSettings.computeLaunchStats()));
        assertThat(restored.computeLaunchStats().validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    @Test
    void coopOptionsAreRecordedInSnapshot() {
        assertThat(coopGameSettings().snapshot().options().containsAll(validCoopOptions()), is(true));
    }

    /// The slots, map and players a service sets up, without any of the options a lobby host would send.
    private static List<GPGMessage.Client.GameSetting> serviceLaunchSettings() {
        List<GPGMessage.Client.GameSetting> settings = new ArrayList<>(List.of(
                new GameOption.Slots(2),
                new GameOption.ScenarioFile("/maps/" + MAP_FOLDER_NAME + "/" + MAP_FOLDER_NAME + "_scenario.lua")));
        settings.addAll(playerOptions(PLAYER_1, 1, TEAM_1));
        settings.addAll(playerOptions(PLAYER_2, 2, TEAM_2));
        return settings;
    }

    private GameSettings serviceGameSettings(GPGMessage.Client.GameSetting... settings) {
        GameSettings serviceSettings = new GameSettings(gameSettingsRepository, SERVICE_GAME_SETUP);
        applyTo(serviceSettings, serviceLaunchSettings());
        applyTo(serviceSettings, List.of(settings));
        return serviceSettings;
    }

    private static GameValidity validityOf(GameSettings settings) {
        return settings.computeLaunchStats().validity();
    }

    @Test
    void serviceGameWithoutOptionsIsValid() {
        assertThat(validityOf(serviceGameSettings()), is(GameValidity.VALID));
    }

    @Test
    void playerControlledGameWithoutOptionsIsNotValid() {
        GameSettings playerControlledSettings = gameSettingsInstance.get();

        applyTo(playerControlledSettings, serviceLaunchSettings());

        assertThat(validityOf(playerControlledSettings), is(not(GameValidity.VALID)));
    }

    /// The service decides the options of its games, so only cheats and unlocked teams it explicitly sets make them
    /// invalid.
    static final List<OptionCase> SERVICE_OPTIONS = List.of(
            new OptionCase(new GameOption.CheatsEnabled(GameOption.TrueFalse.TRUE), GameValidity.CHEATS_ENABLED),
            new OptionCase(new GameOption.CheatsEnabled(new GameOption.Unknown("maybe")), GameValidity.VALID),
            new OptionCase(new GameOption.TeamLock(GameOption.TeamLock.Known.UNLOCKED), GameValidity.UNLOCKED_TEAMS),
            new OptionCase(new GameOption.TeamLock(new GameOption.Unknown("maybe")), GameValidity.VALID),
            new OptionCase(new GameOption.AIReplacement(GameOption.TrueFalse.TRUE), GameValidity.VALID),
            new OptionCase(new GameOption.FogOfWar(GameOption.FogOfWar.Known.NONE), GameValidity.VALID),
            new OptionCase(new GameOption.GameSpeed(GameOption.GameSpeed.Known.FAST), GameValidity.VALID),
            new OptionCase(new GameOption.PrebuiltUnits(GameOption.TrueFalse.TRUE), GameValidity.VALID),
            new OptionCase(new GameOption.NoRushOption(new GameOption.NoRushOption.On(5)), GameValidity.VALID),
            new OptionCase(new GameOption.RestrictedCategories(GameOption.TrueFalse.TRUE), GameValidity.VALID),
            new OptionCase(new GameOption.Unranked(GameOption.TrueFalse.TRUE), GameValidity.VALID),
            new OptionCase(new GameOption.Victory(GameOption.Victory.Known.SANDBOX), GameValidity.VALID),
            new OptionCase(new GameOption.Share(GameOption.Share.Known.TRANSFER_TO_KILLER), GameValidity.VALID));

    @ParameterizedTest
    @FieldSource("SERVICE_OPTIONS")
    void serviceSingleOptionChangeComputesValidity(@SkipInject OptionCase optionCase) {
        assertThat(validityOf(serviceGameSettings(optionCase.option())), is(optionCase.expected()));
    }

    @Test
    void serviceGameOptionIsRecordedInSnapshot() {
        GameSettings serviceSettings = serviceGameSettings(
                new GameOption.Share(GameOption.Share.Known.SHARE_UNTIL_DEATH));

        assertThat(serviceSettings.snapshot().options(),
                   hasItem(new GameOption.Share(GameOption.Share.Known.SHARE_UNTIL_DEATH)));
    }

    @Test
    void serviceGameWithThreeTeamsIsMultiTeam() {
        GameSettings serviceSettings = serviceGameSettings(new GameOption.Slots(3));
        applyTo(serviceSettings, playerOptions(3, 3, 4));

        assertThat(validityOf(serviceSettings), is(GameValidity.MULTI_TEAM));
    }

    @Test
    void serviceGameMultiTeamTakesPrecedenceOverCheats() {
        GameSettings serviceSettings = serviceGameSettings(new GameOption.Slots(3),
                                                           new GameOption.CheatsEnabled(GameOption.TrueFalse.TRUE));
        applyTo(serviceSettings, playerOptions(3, 3, 4));

        assertThat(validityOf(serviceSettings), is(GameValidity.MULTI_TEAM));
    }

    @Test
    void serviceGameWithFfaTeamIsFfaNotRanked() {
        GameSettings serviceSettings = serviceGameSettings(new GameOption.Slots(3),
                                                           new GPGMessage.PlayerOption(PLAYER_1,
                                                                                       new SlotOption.Team(
                                                                                               GameSettings.FFA_TEAM)));
        applyTo(serviceSettings, playerOptions(3, 3, TEAM_2));

        assertThat(validityOf(serviceSettings), is(GameValidity.FFA_NOT_RANKED));
    }

    @Test
    void serviceGameWithSinglePlayerIsSinglePlayer() {
        GameSettings serviceSettings = serviceGameSettings();
        serviceSettings.removePlayer(PLAYER_2);

        assertThat(validityOf(serviceSettings), is(GameValidity.SINGLE_PLAYER));
    }

    @Test
    void serviceGameWithUnevenTeamsIsUnevenTeamsNotRanked() {
        GameSettings serviceSettings = serviceGameSettings(new GameOption.Slots(3));
        applyTo(serviceSettings, playerOptions(3, 3, TEAM_2));

        assertThat(validityOf(serviceSettings), is(GameValidity.UNEVEN_TEAMS_NOT_RANKED));
    }

    /// The service picks the map, so it is valid even if it isn't ranked in the vault.
    @Test
    void serviceGameOnUnrankedMapIsValid() {
        when(gameSettingsRepository.findMap(MAP_FOLDER_NAME)).thenReturn(new FAFMap.Vault(1, false));

        assertThat(validityOf(serviceGameSettings()), is(GameValidity.VALID));
    }

    @Test
    void serviceGameWithUnrankedModIsValid() {
        when(gameSettingsRepository.findMod("uid-1")).thenReturn(new SimMod.Vault("uid-1", "Mod", false));

        assertThat(validityOf(serviceGameSettings(new GPGMessage.GameMods.Uids(List.of("uid-1")))),
                   is(GameValidity.VALID));
    }

    @Test
    void testRestoreFromServiceGameSnapshot() {
        GameSettings serviceSettings = new GameSettings(gameSettingsRepository, SERVICE_GAME_SETUP);
        applyTo(serviceSettings, serviceLaunchSettings());
        GameSettings restored = new GameSettings(gameSettingsRepository, SERVICE_GAME_SETUP);

        restored.restore(serviceSettings.snapshot());

        assertSameSnapshot(restored.snapshot(), serviceSettings.snapshot());
        assertThat(restored.computeLaunchStats(), is(serviceSettings.computeLaunchStats()));
    }

    @Test
    void coopSinglePlayerIsCoopNotRanked() {
        GameSettings coopSettings = coopGameSettings();
        coopSettings.removePlayer(PLAYER_2);

        assertThat(coopSettings.computeLaunchStats().validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    @Test
    void coopPlayersOnOneTeamIsCoopNotRanked() {
        GameSettings coopSettings = coopGameSettings(new GPGMessage.PlayerOption(PLAYER_2,
                                                                                 new SlotOption.Team(TEAM_1)));

        assertThat(coopSettings.computeLaunchStats().validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    @Test
    void coopUnevenTeamsIsCoopNotRanked() {
        GameSettings coopSettings = coopGameSettings();
        applyTo(coopSettings, playerOptions(3, 3, TEAM_1));

        assertThat(coopSettings.computeLaunchStats().validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    @Test
    void coopOnUnrankedMapIsCoopNotRanked() {
        when(gameSettingsRepository.findMap(MAP_FOLDER_NAME)).thenReturn(new FAFMap.Vault(1, false));

        assertThat(coopGameSettings().computeLaunchStats().validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    @Test
    void coopWithThreeTeamsIsCoopNotRanked() {
        GameSettings coopSettings = coopGameSettings();
        applyTo(coopSettings, playerOptions(3, 3, 4));

        assertThat(coopSettings.computeLaunchStats().validity(), is(GameValidity.COOP_NOT_RANKED));
    }

    @Test
    void coopWithUnrankedModIsBadMod() {
        when(gameSettingsRepository.findMod("uid-1")).thenReturn(new SimMod.Vault("uid-1", "Mod", false));

        GameSettings coopSettings = coopGameSettings(new GPGMessage.GameMods.Uids(List.of("uid-1")));

        assertThat(coopSettings.computeLaunchStats().validity(), is(GameValidity.BAD_MOD));
    }

    @Test
    void coopWithAIIsHasAIPlayers() {
        GameSettings coopSettings = coopGameSettings();
        applyTo(coopSettings, aiOptions("AI: Rufus", 3, TEAM_2));

        assertThat(coopSettings.computeLaunchStats().validity(), is(GameValidity.HAS_AI_PLAYERS));
    }

    @Test
    void coopWrongVictoryTakesPrecedenceOverOtherCoopOptions() {
        GameSettings coopSettings = coopGameSettings(
                new GameOption.Victory(GameOption.Victory.Known.DEMORALIZATION),
                new GameOption.TeamSpawn(GameOption.TeamSpawn.Known.RANDOM),
                new GameOption.Difficulty(GameOption.Difficulty.Known.EASY));

        assertThat(coopSettings.computeLaunchStats().validity(), is(GameValidity.WRONG_VICTORY_CONDITION));
    }

    @Test
    void coopGameStatsHaveSandboxVictory() {
        assertThat(coopGameSettings().computeLaunchStats().victory(), is(GameVictory.SANDBOX));
    }

    @Test
    void unrankedModIsBadMod() {
        when(gameSettingsRepository.findMod("mod-uid")).thenReturn(new SimMod.Vault("mod-uid", "Mod", false));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-uid")));

        assertThat(computeValidity(), is(GameValidity.BAD_MOD));
    }

    @Test
    void unknownModIsBadMod() {
        when(gameSettingsRepository.findMod("mod-uid")).thenReturn(new SimMod.Unknown("mod-uid"));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-uid")));

        assertThat(computeValidity(), is(GameValidity.BAD_MOD));
    }

    @Test
    void rankedModIsValid() {
        when(gameSettingsRepository.findMod("mod-uid")).thenReturn(new SimMod.Vault("mod-uid", "Mod", true));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-uid")));

        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    @Test
    void clearingModsRestoresValidity() {
        when(gameSettingsRepository.findMod("mod-uid")).thenReturn(new SimMod.Vault("mod-uid", "Mod", false));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-uid")), new GPGMessage.GameMods.Activated(0));

        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    @Test
    void aiInSlotHasAiPlayers() {
        apply(new GPGMessage.AIOption("AI: Easy", new SlotOption.StartSpot(3)),
              new GPGMessage.AIOption("AI: Easy", new SlotOption.Team(TEAM_2)));

        assertThat(computeValidity(), is(GameValidity.HAS_AI_PLAYERS));
    }

    @Test
    void aiReplacingPlayerHasAiPlayers() {
        apply(new GPGMessage.AIOption("AI: Easy", new SlotOption.StartSpot(2)),
              new GPGMessage.AIOption("AI: Easy", new SlotOption.Team(TEAM_2)));

        assertThat(computeValidity(), is(GameValidity.HAS_AI_PLAYERS));
    }

    @Test
    void clearedAiSlotIsValid() {
        apply(new GPGMessage.AIOption("AI: Easy", new SlotOption.StartSpot(3)),
              new GPGMessage.AIOption("AI: Easy", new SlotOption.Team(TEAM_2)), new GPGMessage.ClearSlot(3));

        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    @Test
    void threeTeamsIsMultiTeam() {
        apply(playerOptions(3, 3, 4));

        assertThat(computeValidity(), is(GameValidity.MULTI_TEAM));
    }

    @Test
    void threePlayerFfaIsMultiTeam() {
        apply(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Team(GameSettings.FFA_TEAM)),
              new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.Team(GameSettings.FFA_TEAM)));
        apply(playerOptions(3, 3, GameSettings.FFA_TEAM));

        assertThat(computeValidity(), is(GameValidity.MULTI_TEAM));
    }

    @Test
    void twoPlayerFfaIsValid() {
        apply(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Team(GameSettings.FFA_TEAM)),
              new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.Team(GameSettings.FFA_TEAM)));

        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    @Test
    void ffaAgainstTeamIsFfaNotRanked() {
        apply(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Team(GameSettings.FFA_TEAM)),
              new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.Team(GameSettings.FFA_TEAM)));
        apply(playerOptions(3, 3, TEAM_2));
        apply(playerOptions(4, 4, TEAM_2));

        assertThat(computeValidity(), is(GameValidity.FFA_NOT_RANKED));
    }

    @Test
    void unevenTeamsIsUnevenTeamsNotRanked() {
        apply(playerOptions(3, 3, TEAM_1));

        assertThat(computeValidity(), is(GameValidity.UNEVEN_TEAMS_NOT_RANKED));
    }

    @Test
    void evenTeamsIsValid() {
        apply(playerOptions(3, 3, TEAM_1));
        apply(playerOptions(4, 4, TEAM_2));

        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    @Test
    void singlePlayerIsSinglePlayer() {
        gameSettings.removePlayer(PLAYER_2);

        assertThat(computeValidity(), is(GameValidity.SINGLE_PLAYER));
    }

    @Test
    void unrankedMapIsBadMap() {
        when(gameSettingsRepository.findMap(MAP_FOLDER_NAME)).thenReturn(new FAFMap.Vault(1, false));

        assertThat(computeValidity(), is(GameValidity.BAD_MAP));
    }

    @Test
    void unknownMapIsBadMap() {
        when(gameSettingsRepository.findMap(MAP_FOLDER_NAME)).thenReturn(FAFMap.Unknown.INSTANCE);

        assertThat(computeValidity(), is(GameValidity.BAD_MAP));
    }

    @Test
    void neroxisMapIsValid() {
        when(gameSettingsRepository.findMap(MAP_FOLDER_NAME)).thenReturn(FAFMap.Neroxis.INSTANCE);

        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    @Test
    void badModTakesPrecedenceOverOtherInvalidSettings() {
        when(gameSettingsRepository.findMod("mod-uid")).thenReturn(new SimMod.Unknown("mod-uid"));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-uid")),
              new GameOption.CheatsEnabled(GameOption.TrueFalse.TRUE),
              new GameOption.Victory(GameOption.Victory.Known.SANDBOX));

        assertThat(computeValidity(), is(GameValidity.BAD_MOD));
    }

    @Test
    void teamPlayerMapContainsDefaultPlayers() {
        assertThat(gameSettings.getTeamPlayerMap(),
                   is(Map.of(TEAM_1, Set.of(PLAYER_1), TEAM_2, Set.of(PLAYER_2))));
    }

    @Test
    void teamPlayerMapGroupsPlayersByTeam() {
        apply(playerOptions(3, 3, TEAM_1));
        apply(playerOptions(4, 4, TEAM_2));

        assertThat(gameSettings.getTeamPlayerMap(),
                   is(Map.of(TEAM_1, Set.of(PLAYER_1, 3), TEAM_2, Set.of(PLAYER_2, 4))));
    }

    @Test
    void teamPlayerMapReflectsTeamChange() {
        apply(new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.Team(TEAM_1)));

        assertThat(gameSettings.getTeamPlayerMap(), is(Map.of(TEAM_1, Set.of(PLAYER_1, PLAYER_2))));
    }

    @Test
    void teamPlayerMapPutsFfaPlayersInFfaTeam() {
        apply(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Team(GameSettings.FFA_TEAM)),
              new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.Team(GameSettings.FFA_TEAM)));

        assertThat(gameSettings.getTeamPlayerMap(),
                   is(Map.of(GameSettings.FFA_TEAM, Set.of(PLAYER_1, PLAYER_2))));
    }

    @Test
    void teamPlayerMapExcludesAi() {
        apply(new GPGMessage.AIOption("AI: Easy", new SlotOption.StartSpot(3)),
              new GPGMessage.AIOption("AI: Easy", new SlotOption.Team(TEAM_2)));

        assertThat(gameSettings.getTeamPlayerMap(),
                   is(Map.of(TEAM_1, Set.of(PLAYER_1), TEAM_2, Set.of(PLAYER_2))));
    }

    @Test
    void teamPlayerMapExcludesRemovedPlayer() {
        gameSettings.removePlayer(PLAYER_2);

        assertThat(gameSettings.getTeamPlayerMap(), is(Map.of(TEAM_1, Set.of(PLAYER_1))));
    }

    @Test
    void observerKeepsGameValid() {
        apply(observerOptions(3));

        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    @Test
    void observerIsNotInGamePlayerStats() {
        apply(observerOptions(3));

        assertThat(gameSettings.computeLaunchStats().playerStats().size(), is(2));
    }

    /// A host can give slot options to any player id, but only players launched into the game count.
    @Test
    void playerNotInGameIsNotInGamePlayerStats() {
        playerOptions(3, 3, TEAM_1).forEach(gameSettings::processGameSetting);

        assertThat(gameSettings.computeLaunchStats().playerStats(),
                   is(Set.of(new GamePlayerStats(new SlotHolder.Player(PLAYER_1), DEFAULT_FACTION, 1, TEAM_1, 1, 1),
                             new GamePlayerStats(new SlotHolder.Player(PLAYER_2), DEFAULT_FACTION, 2, TEAM_2, 2,
                                                 2))));
        assertThat(computeValidity(), is(GameValidity.VALID));
    }

    @Test
    void playerNotInGameDoesNotMakeASinglePlayerGameValid() {
        apply(observerOptions(PLAYER_2));
        playerOptions(3, 2, TEAM_2).forEach(gameSettings::processGameSetting);

        assertThat(computeValidity(), is(GameValidity.SINGLE_PLAYER));
    }

    @Test
    void playerMovedToObserverLeavesSlot() {
        apply(observerOptions(PLAYER_2));

        assertThat(computeValidity(), is(GameValidity.SINGLE_PLAYER));
    }

    @Test
    void playerChangingSlotLeavesPreviousSlot() {
        apply(new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.StartSpot(3)));

        assertThat(computeValidity(), is(GameValidity.VALID));
        assertThat(gameSettings.computeLaunchStats().playerStats().size(), is(2));
    }

    record VictoryCase(
            GameOption.Victory.Value victory,
            GameVictory expected
    ) {}

    static final List<VictoryCase> VICTORIES = List.of(
            new VictoryCase(GameOption.Victory.Known.DEMORALIZATION, GameVictory.DEMORALIZATION),
            new VictoryCase(GameOption.Victory.Known.DOMINATION, GameVictory.DOMINATION),
            new VictoryCase(GameOption.Victory.Known.ERADICATION, GameVictory.ERADICATION),
            new VictoryCase(GameOption.Victory.Known.SANDBOX, GameVictory.SANDBOX),
            new VictoryCase(GameOption.Victory.Known.DECAPITATION, GameVictory.DECAPITATION),
            new VictoryCase(new GameOption.Unknown("custom"), GameVictory.SANDBOX));

    @ParameterizedTest
    @FieldSource("VICTORIES")
    void gameStatsHaveVictory(@SkipInject VictoryCase victoryCase) {
        apply(new GameOption.Victory(victoryCase.victory()));

        assertThat(gameSettings.computeLaunchStats().victory(), is(victoryCase.expected()));
    }

    static final GamePlayerStats PLAYER_1_STATS = expectedStats(new SlotHolder.Player(PLAYER_1), 1, TEAM_1);
    static final GamePlayerStats PLAYER_2_STATS = expectedStats(new SlotHolder.Player(PLAYER_2), 2, TEAM_2);

    /// @param settings applied on top of the default state
    /// @param expected the player stats expected from [GameSettings#computeLaunchStats()]
    record PlayerStatsCase(
            String description,
            List<GPGMessage.Client.GameSetting> settings,
            Set<GamePlayerStats> expected
    ) {
        @Override
        public String toString() {
            return description;
        }
    }

    static final List<PlayerStatsCase> PLAYER_STATS = List.of(
            new PlayerStatsCase("Default players", List.of(), Set.of(PLAYER_1_STATS, PLAYER_2_STATS)),
            new PlayerStatsCase("Player with all options",
                                playerOptions(3, 3, TEAM_1, 5, 2, 7),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS,
                                       new GamePlayerStats(new SlotHolder.Player(3), 2, 7, TEAM_1, 5, 3))),
            new PlayerStatsCase("Player with only slot",
                                List.of(new GPGMessage.PlayerOption(3, new SlotOption.StartSpot(3))),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS,
                                       new GamePlayerStats(new SlotHolder.Player(3), 5, -1, -1, -1, 3))),
            new PlayerStatsCase("Player options before slot",
                                List.of(new GPGMessage.PlayerOption(3, new SlotOption.Team(TEAM_1)),
                                        new GPGMessage.PlayerOption(3, new SlotOption.Army(5)),
                                        new GPGMessage.PlayerOption(3, new SlotOption.Faction(2)),
                                        new GPGMessage.PlayerOption(3, new SlotOption.Color(7)),
                                        new GPGMessage.PlayerOption(3, new SlotOption.StartSpot(3))),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS,
                                       new GamePlayerStats(new SlotHolder.Player(3), 2, 7, TEAM_1, 5, 3))),
            new PlayerStatsCase("Player options without slot",
                                List.of(new GPGMessage.PlayerOption(3, new SlotOption.Team(TEAM_1)),
                                        new GPGMessage.PlayerOption(3, new SlotOption.Faction(2))),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS)),
            new PlayerStatsCase("Faction changed",
                                List.of(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Faction(3))),
                                Set.of(new GamePlayerStats(new SlotHolder.Player(PLAYER_1), 3, 1, TEAM_1, 1, 1),
                                       PLAYER_2_STATS)),
            new PlayerStatsCase("Color changed",
                                List.of(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Color(6))),
                                Set.of(new GamePlayerStats(new SlotHolder.Player(PLAYER_1), DEFAULT_FACTION, 6,
                                                           TEAM_1, 1, 1), PLAYER_2_STATS)),
            new PlayerStatsCase("Team changed",
                                List.of(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Team(TEAM_2))),
                                Set.of(new GamePlayerStats(new SlotHolder.Player(PLAYER_1), DEFAULT_FACTION, 1,
                                                           TEAM_2, 1, 1), PLAYER_2_STATS)),
            new PlayerStatsCase("Army changed",
                                List.of(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.Army(4))),
                                Set.of(new GamePlayerStats(new SlotHolder.Player(PLAYER_1), DEFAULT_FACTION, 1,
                                                           TEAM_1, 4, 1), PLAYER_2_STATS)),
            new PlayerStatsCase("Player moved to empty slot",
                                List.of(new GPGMessage.PlayerOption(PLAYER_1, new SlotOption.StartSpot(3))),
                                Set.of(new GamePlayerStats(new SlotHolder.Player(PLAYER_1), DEFAULT_FACTION, 1,
                                                           TEAM_1, 1, 3), PLAYER_2_STATS)),
            new PlayerStatsCase("Player moved to observer", observerOptions(PLAYER_2), Set.of(PLAYER_1_STATS)),
            new PlayerStatsCase("Observer", observerOptions(3), Set.of(PLAYER_1_STATS, PLAYER_2_STATS)),
            new PlayerStatsCase("Player slot cleared", List.of(new GPGMessage.ClearSlot(2)), Set.of(PLAYER_1_STATS)),
            new PlayerStatsCase("AI with default options",
                                aiOptions("AI: Easy", 3, TEAM_2),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS,
                                       expectedStats(new SlotHolder.AI("AI: Easy"), 3, TEAM_2))),
            new PlayerStatsCase("AI with all options",
                                aiOptions("AI: Hard", 4, TEAM_1, 6, 3, 8),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS,
                                       new GamePlayerStats(new SlotHolder.AI("AI: Hard"), 3, 8, TEAM_1, 6, 4))),
            new PlayerStatsCase("Multiple AIs",
                                concat(aiOptions("AI: Easy", 3, TEAM_1), aiOptions("AI: Hard", 4, TEAM_2)),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS,
                                       expectedStats(new SlotHolder.AI("AI: Easy"), 3, TEAM_1),
                                       expectedStats(new SlotHolder.AI("AI: Hard"), 4, TEAM_2))),
            new PlayerStatsCase("AI replaces player in slot",
                                aiOptions("AI: Easy", 2, TEAM_2),
                                Set.of(PLAYER_1_STATS, expectedStats(new SlotHolder.AI("AI: Easy"), 2, TEAM_2))),
            new PlayerStatsCase("Player replaces AI in slot",
                                concat(aiOptions("AI: Easy", 3, TEAM_2), playerOptions(3, 3, TEAM_1)),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS,
                                       expectedStats(new SlotHolder.Player(3), 3, TEAM_1))),
            new PlayerStatsCase("AI moved to empty slot",
                                concat(aiOptions("AI: Easy", 3, TEAM_2),
                                       List.of(new GPGMessage.AIOption("AI: Easy", new SlotOption.StartSpot(4)))),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS,
                                       new GamePlayerStats(new SlotHolder.AI("AI: Easy"), DEFAULT_FACTION, 3, TEAM_2,
                                                           3, 4))),
            new PlayerStatsCase("AI slot cleared",
                                concat(aiOptions("AI: Easy", 3, TEAM_2), List.of(new GPGMessage.ClearSlot(3))),
                                Set.of(PLAYER_1_STATS, PLAYER_2_STATS)));

    @ParameterizedTest
    @FieldSource("PLAYER_STATS")
    void gameStatsHavePlayerStats(@SkipInject PlayerStatsCase playerStatsCase) {
        apply(playerStatsCase.settings());

        assertThat(gameSettings.computeLaunchStats().playerStats(), is(playerStatsCase.expected()));
    }

    @Test
    void numSlotsIsDefault() {
        assertThat(gameSettings.getNumSlots(), is(NUM_SLOTS));
    }

    @Test
    void numSlotsIncreases() {
        apply(new GameOption.Slots(12));

        assertThat(gameSettings.getNumSlots(), is(12));
    }

    @Test
    void numSlotsDecreases() {
        apply(new GameOption.Slots(4));

        assertThat(gameSettings.getNumSlots(), is(4));
    }

    @Test
    void numSlotsUnchangedByClearSlot() {
        apply(new GPGMessage.ClearSlot(1));

        assertThat(gameSettings.getNumSlots(), is(NUM_SLOTS));
    }

    @Test
    void decreasingSlotsKeepsPlayersInRemainingSlots() {
        apply(new GameOption.Slots(2));

        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS, PLAYER_2_STATS)));
    }

    @Test
    void decreasingSlotsRemovesPlayersInRemovedSlots() {
        apply(new GameOption.Slots(1));

        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS)));
    }

    @Test
    void playerRemovedByDecreasingSlotsStaysRemovedWhenSlotsIncrease() {
        apply(new GameOption.Slots(1));
        apply(new GameOption.Slots(NUM_SLOTS));

        assertThat(gameSettings.getNumSlots(), is(NUM_SLOTS));
        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS)));
    }

    @Test
    void aiRemovedByDecreasingSlotsStaysRemovedWhenSlotsIncrease() {
        apply(aiOptions("AI: Easy", 3, TEAM_2));
        apply(new GameOption.Slots(2));
        apply(new GameOption.Slots(NUM_SLOTS));

        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS, PLAYER_2_STATS)));
    }

    @Test
    void playerRemovedByDecreasingSlotsCanRetakeSlotAfterIncrease() {
        apply(new GameOption.Slots(1));
        apply(new GameOption.Slots(NUM_SLOTS));

        apply(new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.StartSpot(2)));

        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS, PLAYER_2_STATS)));
    }

    @Test
    void playerInSlotAboveLimitDoesNotAddSlot() {
        apply(playerOptions(3, NUM_SLOTS + 1, TEAM_1));

        assertThat(gameSettings.getNumSlots(), is(NUM_SLOTS));
        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS, PLAYER_2_STATS)));
    }

    @Test
    void aiInSlotAboveLimitDoesNotAddSlot() {
        apply(aiOptions("AI: Easy", NUM_SLOTS + 1, TEAM_2));

        assertThat(gameSettings.getNumSlots(), is(NUM_SLOTS));
        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS, PLAYER_2_STATS)));
    }

    @Test
    void playerInSlotAboveLimitStaysOutWhenSlotsIncrease() {
        apply(playerOptions(3, NUM_SLOTS + 1, TEAM_1));
        apply(new GameOption.Slots(NUM_SLOTS + 1));

        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS, PLAYER_2_STATS)));
    }

    @Test
    void aiInSlotAboveLimitStaysOutWhenSlotsIncrease() {
        apply(aiOptions("AI: Easy", NUM_SLOTS + 1, TEAM_2));
        apply(new GameOption.Slots(NUM_SLOTS + 1));

        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS, PLAYER_2_STATS)));
    }

    @Test
    void playerMovedAboveLimitLeavesSlot() {
        apply(new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.StartSpot(NUM_SLOTS + 1)));

        assertThat(gameSettings.getNumSlots(), is(NUM_SLOTS));
        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS)));
    }

    @Test
    void playerInSlotRemovedByLimitCannotRejoinIt() {
        apply(new GameOption.Slots(1));
        apply(new GPGMessage.PlayerOption(PLAYER_2, new SlotOption.StartSpot(2)));

        assertThat(gameSettings.getNumSlots(), is(1));
        assertThat(gameSettings.computeLaunchStats().playerStats(), is(Set.of(PLAYER_1_STATS)));
    }

    @Test
    void clearSlotAboveLimitDoesNotAddSlot() {
        apply(new GPGMessage.ClearSlot(NUM_SLOTS + 1));

        assertThat(gameSettings.getNumSlots(), is(NUM_SLOTS));
    }

    @Test
    void simModsEmptyByDefault() {
        assertThat(gameSettings.getSimMods(), is(Map.of()));
    }

    @Test
    void simModsContainModNames() {
        when(gameSettingsRepository.findMod("mod-1")).thenReturn(new SimMod.Vault("mod-1", "Mod 1", true));
        when(gameSettingsRepository.findMod("mod-2")).thenReturn(new SimMod.Vault("mod-2", "Mod 2", false));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-1", "mod-2")));

        assertThat(gameSettings.getSimMods(), is(Map.of("mod-1", "Mod 1", "mod-2", "Mod 2")));
    }

    @Test
    void simModsContainUnknownMod() {
        when(gameSettingsRepository.findMod("mod-1")).thenReturn(new SimMod.Unknown("mod-1"));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-1")));

        assertThat(gameSettings.getSimMods(), is(Map.of("mod-1", "Unknown Sim Mod")));
    }

    @Test
    void simModsReplacedByNewUids() {
        when(gameSettingsRepository.findMod("mod-1")).thenReturn(new SimMod.Vault("mod-1", "Mod 1", true));
        when(gameSettingsRepository.findMod("mod-2")).thenReturn(new SimMod.Vault("mod-2", "Mod 2", true));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-1")), new GPGMessage.GameMods.Uids(List.of("mod-2")));

        assertThat(gameSettings.getSimMods(), is(Map.of("mod-2", "Mod 2")));
    }

    @Test
    void simModsClearedWhenNoneActivated() {
        when(gameSettingsRepository.findMod("mod-1")).thenReturn(new SimMod.Vault("mod-1", "Mod 1", true));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-1")), new GPGMessage.GameMods.Activated(0));

        assertThat(gameSettings.getSimMods(), is(Map.of()));
    }

    @Test
    void simModsKeptWhenSomeActivated() {
        when(gameSettingsRepository.findMod("mod-1")).thenReturn(new SimMod.Vault("mod-1", "Mod 1", true));

        apply(new GPGMessage.GameMods.Uids(List.of("mod-1")), new GPGMessage.GameMods.Activated(1));

        assertThat(gameSettings.getSimMods(), is(Map.of("mod-1", "Mod 1")));
    }

    private static List<GPGMessage.Client.GameSetting> concat(List<GPGMessage.Client.GameSetting> first,
                                                              List<GPGMessage.Client.GameSetting> second) {
        List<GPGMessage.Client.GameSetting> settings = new ArrayList<>(first);
        settings.addAll(second);
        return settings;
    }

    static class GameSetupProducer {
        @Produces
        @Dependent
        GameSetup gameSetup() {
            return GAME_SETUP;
        }
    }
}
