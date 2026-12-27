package com.faforever.server.game.instance;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
import com.faforever.server.game.dto.GamePlayer;
import com.faforever.server.game.dto.GameSnapshot;
import com.faforever.server.game.dto.setting.FAFMap;
import com.faforever.server.game.dto.setting.SimMod;
import com.faforever.server.game.dto.setting.SlotHolder;
import com.faforever.server.game.dto.stat.GameLaunchStats;
import com.faforever.server.game.dto.stat.GamePlayerStats;
import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.GameOption;
import com.faforever.server.message.client.dto.GameType;
import com.faforever.server.message.client.dto.KeyValue;
import com.faforever.server.message.client.dto.OptionValue;
import com.faforever.server.message.client.dto.SlotOption;
import jakarta.enterprise.context.Dependent;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@Dependent
class GameSettings {

    public static final int FFA_TEAM = 1;
    /// The longest title `game_stats.gameName` can hold.
    static final int MAX_TITLE_LENGTH = 128;

    private final GameSettingsRepository gameSettingsHandlerRepository;

    private final GameType gameType;

    private final Map<Integer, GamePlayer> registeredPlayerMap = new ConcurrentHashMap<>();
    private final Map<SlotHolder.Occupied, SlotProperties> slotHolderProperties = new ConcurrentHashMap<>();

    @Getter
    private String gameTitle;
    @Getter
    private String mapFolderName;
    private int numSlots;
    private Set<SimMod> simMods = Set.of();
    private final Map<Class<? extends GameOption<?>>, GameOption<?>> knownOptions = new ConcurrentHashMap<>();
    private final Map<String, OptionValue> otherOptions = new ConcurrentHashMap<>();
    private @Nullable GameLaunchStats launchStats;

    GameSettings(GameSettingsRepository gameSettingsHandlerRepository, GameSetup gameSetup) {
        this.gameSettingsHandlerRepository = gameSettingsHandlerRepository;
        this.gameType = gameSetup.details().gameType();
        this.gameTitle = normalizeTitle(gameSetup.title());
        this.mapFolderName = gameSetup.mapName();
    }

    static boolean isValidTitle(String title) {
        return !title.isBlank() && title.chars().allMatch(character -> character < 128);
    }

    static String normalizeTitle(String title) {
        String stripped = title.strip();
        return stripped.length() > MAX_TITLE_LENGTH ? stripped.substring(0, MAX_TITLE_LENGTH) : stripped;
    }

    void processGameSetting(GPGMessage.Client.GameSetting gameSetting) {
        switch (gameSetting) {
            case GPGMessage.Client.SlotSetting slotSetting -> handleSlotSetting(slotSetting);
            case GameOption<?> gameOption -> handleGameOption(gameOption);
            case GPGMessage.ClearSlot(int slot) -> clearSlot(slot);
            case GPGMessage.GameMods.Uids(Collection<String> uids) -> setSimMods(uids);
            case GPGMessage.GameMods.Activated(int count) -> {
                if (count == 0) {
                    clearSimMods();
                }
            }
        }
    }

    private void handleGameOption(GameOption<?> gameOption) {
        switch (gameOption) {
            case GameOption.ScenarioFile(Path value) -> mapFolderName = value.getName(1).toString();
            case GameOption.Title(String value) -> {
                if (isValidTitle(value)) {
                    gameTitle = normalizeTitle(value);
                } else {
                    LOG.warn("Ignoring invalid game title {}", value);
                }
            }
            case GameOption.Slots(Integer value) -> updateNumSlots(value);
            case GameOption<?> option -> storeOption(option);
        }
    }

    private void updateNumSlots(int value) {
        int previousNumSlots = numSlots;
        numSlots = value;
        for (int i = numSlots + 1; i <= previousNumSlots; i++) {
            clearSlot(i);
        }
    }

    @SuppressWarnings("unchecked")
    private void storeOption(GameOption<?> gameOption) {
        switch (gameOption) {
            case GameOption.Other(String key, OptionValue value) -> {
                LOG.debug("Received other game option {}: {}", key, value);
                otherOptions.put(key.toLowerCase(Locale.ROOT), value);
            }
            case GameOption<?> _ ->
                    knownOptions.put((Class<? extends GameOption<?>>) gameOption.getClass(), gameOption);
        }
    }

    private void handleSlotSetting(GPGMessage.Client.SlotSetting slotSetting) {
        SlotHolder.Occupied slotHolder = switch (slotSetting) {
            case GPGMessage.PlayerOption(int playerId, _) -> new SlotHolder.Player(playerId);
            case GPGMessage.AIOption(String aiName, _) -> new SlotHolder.AI(aiName);
        };
        handleSlotOption(slotSetting.option(), slotHolder);
    }

    private void handleSlotOption(SlotOption<?> option, SlotHolder.Occupied slotHolder) {
        if (option instanceof SlotOption.StartSpot(Integer startSpot) && startSpot > numSlots) {
            // Like a spot removed by decreasing Slots: the holder stays out even if Slots later grows to include it
            LOG.warn("Start spot received outside bounds set by Slots: {} {}", slotHolder, option);
            option = new SlotOption.StartSpot(-1);
        } else if (option instanceof SlotOption.StartSpot(Integer startSpot) && startSpot > 0) {
            // The latest holder to take a start spot replaces whoever was on it
            clearSlot(startSpot, slotHolder);
        }
        slotHolderProperties.computeIfAbsent(slotHolder, _ -> new SlotProperties()).handleSlotOption(option);
    }

    private void clearSlot(int slot) {
        clearSlot(slot, null);
    }

    /// Removes the AI on the start spot and moves a player on it off it, unless they are `keep`.
    private void clearSlot(int slot, SlotHolder.@Nullable Occupied keep) {
        for (Iterator<Map.Entry<SlotHolder.Occupied, SlotProperties>> iterator = slotHolderProperties.entrySet()
                                                                                                     .iterator(); iterator.hasNext(); ) {
            Map.Entry<SlotHolder.Occupied, SlotProperties> occupiedSlotPropertiesEntry = iterator.next();
            if (occupiedSlotPropertiesEntry.getValue().startSpot() == slot &&
                !occupiedSlotPropertiesEntry.getKey().equals(keep)) {
                switch (occupiedSlotPropertiesEntry.getKey()) {
                    case SlotHolder.Player _ -> occupiedSlotPropertiesEntry.getValue().resetStartSpot();
                    case SlotHolder.AI _ -> iterator.remove();
                }
            }
        }
    }

    private void setSimMods(Collection<String> simMods) {
        this.simMods = simMods.stream().map(gameSettingsHandlerRepository::findMod).collect(Collectors.toSet());
    }

    private void clearSimMods() {
        simMods = Set.of();
    }

    void registerPlayer(GamePlayer player) {
        registeredPlayerMap.put(player.id(), player);
    }

    void removePlayer(int playerId) {
        registeredPlayerMap.remove(playerId);
        SlotHolder.Player slotHolder = new SlotHolder.Player(playerId);
        SlotProperties removedSlotProperties = slotHolderProperties.remove(slotHolder);
        if (removedSlotProperties == null) {
            LOG.warn("Removed player with no slot properties");
        }
    }

    Map<Integer, Set<Integer>> getTeamPlayerMap() {
        Map<Integer, Set<Integer>> map = new HashMap<>();
        slotHolderProperties.forEach((key, value) -> {
            if (key instanceof SlotHolder.Player(int playerId)) {
                map.computeIfAbsent(value.team(), _ -> new HashSet<>()).add(playerId);
            }
        });
        return map;
    }

    int getNumSlots() {
        return numSlots;
    }

    public Map<String, String> getSimMods() {
        return simMods.stream().collect(Collectors.toMap(SimMod::uid, SimMod::name));
    }

    GameSnapshot.Settings snapshot() {
        // GameOption.of never parses a known key as Other, so the other options can't replace a known one
        List<GameSnapshot.Option> gameOptions = new ArrayList<>();
        otherOptions.forEach((key, value) -> gameOptions.add(new GameSnapshot.Option(key, value.strValue())));
        knownOptions.values()
                    .forEach(gameOption -> gameOptions.add(
                            new GameSnapshot.Option(gameOption.key(), snapshotValue(gameOption.value()))));
        List<GameSnapshot.SlotOption> slotOptions = slotHolderProperties.entrySet().stream().flatMap(entry -> {
            List<GameSnapshot.Option> options = new ArrayList<>();
            SlotProperties slotProperties = entry.getValue();
            slotProperties.getOtherOptions()
                          .forEach((key, value) -> options.add(new GameSnapshot.Option(key, value.strValue())));
            slotProperties.getKnownOptions()
                          .values()
                          .forEach(slotOption -> options.add(
                                  new GameSnapshot.Option(slotOption.key(), snapshotValue(slotOption.value()))));
            GameSnapshot.Holder holder = switch (entry.getKey()) {
                case SlotHolder.AI(String name) -> new GameSnapshot.Holder.AI(name);
                case SlotHolder.Player(int playerId) -> new GameSnapshot.Holder.Player(playerId);
            };
            return options.stream().map(keyValue -> new GameSnapshot.SlotOption(holder, keyValue));
        }).toList();
        List<GameSnapshot.Mod> mods = simMods.stream().map(GameSnapshot.Mod::of).toList();
        return new GameSnapshot.Settings(gameTitle, mapFolderName, numSlots, gameOptions, slotOptions,
                                         List.copyOf(registeredPlayerMap.values()), mods);
    }

    void restore(GameSnapshot.Settings settings) {
        slotHolderProperties.clear();
        registeredPlayerMap.clear();
        knownOptions.clear();
        otherOptions.clear();

        gameTitle = settings.title();
        mapFolderName = settings.mapFolderName();
        updateNumSlots(settings.numSlots());
        settings.options()
                .stream()
                .map(option -> new KeyValue(option.key(), new OptionValue.Str(option.value())))
                .map(GameOption::of)
                .forEach(this::handleGameOption);
        settings.registeredPlayers().forEach(this::registerPlayer);
        settings.slotOptions()
                .forEach(slotOption -> handleSlotOption(
                        SlotOption.of(slotOption.option().key(), new OptionValue.Str(slotOption.option().value())),
                        switch (slotOption.slotHolder()) {
                            case GameSnapshot.Holder.AI(String name) -> new SlotHolder.AI(name);
                            case GameSnapshot.Holder.Player(int playerId) -> new SlotHolder.Player(playerId);
                        }));
        simMods = settings.simMods().stream().map(GameSnapshot.Mod::toSimMod).collect(Collectors.toSet());
    }

    private static String snapshotValue(Object value) {
        return switch (value) {
            case GameOption.Unknown(String unknown) -> unknown;
            case GameOption.NoRushOption.On(int minutes) -> Integer.toString(minutes);
            case GameOption.NoRushOption.Off _ -> "off";
            // Share option values are the names without underscores
            case GameOption.Share.Known share -> share.name().replace("_", "");
            case Enum<?> known -> known.name();
            case Integer integer -> Integer.toString(integer);
            default -> throw new IllegalArgumentException(
                    "Unknown game option value of type %s and value %s".formatted(value.getClass(), value));
        };
    }

    GameLaunchStats computeLaunchStats() {
        if (launchStats != null) {
            return launchStats;
        }

        Set<GamePlayerStats> gamePlayerStats = getGamePlayerStats();
        FAFMap map = gameSettingsHandlerRepository.findMap(mapFolderName);
        GameValidity validity = computePrelaunchValidity(gamePlayerStats, map);
        GameVictory victory = switch (optionValue(GameOption.Victory.class)) {
            case GameOption.Victory.Known.DEMORALIZATION ->
                    GameVictory.DEMORALIZATION;
            case GameOption.Victory.Known.DOMINATION -> GameVictory.DOMINATION;
            case GameOption.Victory.Known.DECAPITATION -> GameVictory.DECAPITATION;
            case GameOption.Victory.Known.SANDBOX -> GameVictory.SANDBOX;
            case GameOption.Victory.Known.ERADICATION -> GameVictory.ERADICATION;
            case GameOption.Unknown(String unknown) -> {
                LOG.warn("Unknown victory set {}. Saving as sandbox instead", unknown);
                yield GameVictory.SANDBOX;
            }
            case null -> {
                LOG.warn("No victory set. Saving as sandbox instead");
                yield GameVictory.SANDBOX;
            }
        };

        Set<String> simModUids = simMods.stream().map(SimMod::uid).collect(Collectors.toSet());
        launchStats = new GameLaunchStats(gameTitle, map, validity, victory, gamePlayerStats, simModUids);
        return launchStats;
    }

    Set<GamePlayerStats> getGamePlayerStats() {
        return slotHolderProperties.entrySet()
                                   .stream()
                                   .filter(entry -> entry.getValue().startSpot() > 0 &&
                                                    entry.getValue().startSpot() <= numSlots)
                                   .filter(entry -> switch (entry.getKey()) {
                                       case SlotHolder.Player(int playerId) ->
                                               registeredPlayerMap.containsKey(playerId);
                                       case SlotHolder.AI _ -> true;
                                   })
                                   .map(entry -> {
                                       SlotProperties slotProperties = entry.getValue();
                                       return new GamePlayerStats(entry.getKey(), slotProperties.faction(),
                                                                  slotProperties.color(),
                                                                  slotProperties.team(),
                                                                  slotProperties.army(),
                                                                  slotProperties.startSpot());
                                   })
                                   .collect(Collectors.toSet());
    }

    Map<Integer, GamePlayer> getRegisteredPlayerMap() {
        return Map.copyOf(registeredPlayerMap);
    }

    private GameValidity computePrelaunchValidity(Set<GamePlayerStats> gamePlayerStats, FAFMap map) {
        return switch (gameType) {
            case GameType.PlayerControlled.COOP -> computeCoopValidity(gamePlayerStats);
            case GameType.PlayerControlled.CUSTOM -> computeCustomValidity(gamePlayerStats, map);
            case GameType.ServiceControlled _ -> computeServiceValidity(gamePlayerStats);
        };
    }

    private GameValidity computeServiceValidity(Set<GamePlayerStats> gamePlayerStats) {
        Map<Integer, Long> teamSizeMap = gamePlayerStats.stream()
                                                        .collect(Collectors.groupingBy(GamePlayerStats::teamIndex,
                                                                                       Collectors.counting()));
        if (teamSizeMap.size() > 2 || teamSizeMap.getOrDefault(FFA_TEAM, 0L) > 2) {
            return GameValidity.MULTI_TEAM;
        }

        if (optionValue(GameOption.CheatsEnabled.class) == GameOption.TrueFalse.TRUE) {
            return GameValidity.CHEATS_ENABLED;
        }

        if (optionValue(GameOption.TeamLock.class) == GameOption.TeamLock.Known.UNLOCKED) {
            return GameValidity.UNLOCKED_TEAMS;
        }

        long numPlayers = teamSizeMap.values().stream().mapToLong(Long::longValue).sum();
        if (numPlayers > 2 && teamSizeMap.containsKey(FFA_TEAM)) {
            return GameValidity.FFA_NOT_RANKED;
        }

        if (numPlayers < 2) {
            return GameValidity.SINGLE_PLAYER;
        }

        if (Set.copyOf(teamSizeMap.values()).size() != 1) {
            return GameValidity.UNEVEN_TEAMS_NOT_RANKED;
        }

        return GameValidity.VALID;
    }

    private GameValidity computeCustomValidity(Set<GamePlayerStats> gamePlayerStats, FAFMap map) {
        if (!simMods.stream().allMatch(SimMod::ranked)) {
            return GameValidity.BAD_MOD;
        }

        if (gamePlayerStats.stream()
                           .map(GamePlayerStats::slotHolder)
                           .anyMatch(slotHolder -> slotHolder instanceof SlotHolder.AI)) {
            return GameValidity.HAS_AI_PLAYERS;
        }

        Map<Integer, Long> teamSizeMap = gamePlayerStats.stream()
                                                        .collect(Collectors.groupingBy(GamePlayerStats::teamIndex,
                                                                                       Collectors.counting()));
        if (teamSizeMap.size() > 2 || teamSizeMap.getOrDefault(FFA_TEAM, 0L) > 2) {
            return GameValidity.MULTI_TEAM;
        }

        if (optionValue(GameOption.AIReplacement.class) != GameOption.TrueFalse.FALSE) {
            return GameValidity.HAS_AI_PLAYERS;
        }

        if (optionValue(GameOption.FogOfWar.class) != GameOption.FogOfWar.Known.EXPLORED) {
            return GameValidity.NO_FOG_OF_WAR;
        }

        if (optionValue(GameOption.CheatsEnabled.class) != GameOption.TrueFalse.FALSE ||
            optionValue(GameOption.GameSpeed.class) != GameOption.GameSpeed.Known.NORMAL) {
            return GameValidity.CHEATS_ENABLED;
        }

        if (optionValue(GameOption.PrebuiltUnits.class) != GameOption.TrueFalse.FALSE) {
            return GameValidity.PREBUILT_ENABLED;
        }

        if (!(optionValue(GameOption.NoRushOption.class) instanceof GameOption.NoRushOption.Off)) {
            return GameValidity.NORUSH_ENABLED;
        }

        if (optionValue(GameOption.RestrictedCategories.class) != GameOption.TrueFalse.FALSE) {
            return GameValidity.BAD_UNIT_RESTRICTIONS;
        }

        if (optionValue(GameOption.TeamLock.class) != GameOption.TeamLock.Known.LOCKED) {
            return GameValidity.UNLOCKED_TEAMS;
        }

        if (optionValue(GameOption.Unranked.class) != GameOption.TrueFalse.FALSE) {
            return GameValidity.HOST_SET_UNRANKED;
        }

        long numPlayers = teamSizeMap.values().stream().mapToLong(Long::longValue).sum();
        if (numPlayers > 2 && teamSizeMap.containsKey(FFA_TEAM)) {
            return GameValidity.FFA_NOT_RANKED;
        }

        if (numPlayers < 2) {
            return GameValidity.SINGLE_PLAYER;
        }

        if (Set.copyOf(teamSizeMap.values()).size() != 1) {
            return GameValidity.UNEVEN_TEAMS_NOT_RANKED;
        }

        GameOption.Victory.Value victory = optionValue(GameOption.Victory.class);
        GameOption.Share.Value share = optionValue(GameOption.Share.class);
        Set<GameOption.Victory.Value> rankedVictories = Set.of(GameOption.Victory.Known.DECAPITATION,
                                                               GameOption.Victory.Known.DEMORALIZATION);
        Set<GameOption.Share.Value> rankedShares = Set.of(GameOption.Share.Known.SHARE_UNTIL_DEATH,
                                                          GameOption.Share.Known.FULL_SHARE,
                                                          GameOption.Share.Known.PARTIAL_SHARE);
        // Set.of throws on contains(null)
        if (victory == null || !rankedVictories.contains(victory) || share == null || !rankedShares.contains(share)) {
            return GameValidity.WRONG_VICTORY_CONDITION;
        }

        if (!map.ranked()) {
            return GameValidity.BAD_MAP;
        }

        return GameValidity.VALID;
    }

    private GameValidity computeCoopValidity(Set<GamePlayerStats> gamePlayerStats) {
        if (!simMods.stream().allMatch(SimMod::ranked)) {
            return GameValidity.BAD_MOD;
        }

        if (gamePlayerStats.stream()
                           .map(GamePlayerStats::slotHolder)
                           .anyMatch(slotHolder -> slotHolder instanceof SlotHolder.AI)) {
            return GameValidity.HAS_AI_PLAYERS;
        }

        if (optionValue(GameOption.AIReplacement.class) != GameOption.TrueFalse.FALSE) {
            return GameValidity.HAS_AI_PLAYERS;
        }

        if (optionValue(GameOption.FogOfWar.class) != GameOption.FogOfWar.Known.EXPLORED) {
            return GameValidity.NO_FOG_OF_WAR;
        }

        if (optionValue(GameOption.CheatsEnabled.class) != GameOption.TrueFalse.FALSE ||
            optionValue(GameOption.GameSpeed.class) != GameOption.GameSpeed.Known.NORMAL) {
            return GameValidity.CHEATS_ENABLED;
        }

        if (optionValue(GameOption.PrebuiltUnits.class) != GameOption.TrueFalse.FALSE) {
            return GameValidity.PREBUILT_ENABLED;
        }

        if (optionValue(GameOption.TeamLock.class) != GameOption.TeamLock.Known.LOCKED) {
            return GameValidity.UNLOCKED_TEAMS;
        }

        if (optionValue(GameOption.Unranked.class) != GameOption.TrueFalse.FALSE) {
            return GameValidity.HOST_SET_UNRANKED;
        }

        if (optionValue(GameOption.Victory.class) != GameOption.Victory.Known.SANDBOX) {
            return GameValidity.WRONG_VICTORY_CONDITION;
        }

        if (optionValue(GameOption.TeamSpawn.class) != GameOption.TeamSpawn.Known.FIXED) {
            return GameValidity.SPAWN_NOT_FIXED;
        }

        if (optionValue(GameOption.RevealCivilians.class) != GameOption.TrueFalse.FALSE) {
            return GameValidity.CIVILIANS_REVEALED;
        }

        if (optionValue(GameOption.Difficulty.class) != GameOption.Difficulty.Known.HARD) {
            return GameValidity.WRONG_DIFFICULTY;
        }

        if (optionValue(GameOption.Expansion.class) != GameOption.TrueFalse.TRUE) {
            return GameValidity.EXPANSION_DISABLED;
        }

        return GameValidity.COOP_NOT_RANKED;
    }

    @SuppressWarnings("unchecked")
    private <T> @Nullable T optionValue(Class<? extends GameOption<T>> optionClass) {
        GameOption<?> currentOption = knownOptions.get(optionClass);
        return currentOption == null ? null : (T) currentOption.value();
    }

    @Getter
    private static class SlotProperties {
        private final Map<Class<? extends SlotOption<?>>, SlotOption<?>> knownOptions = new ConcurrentHashMap<>();
        private final Map<String, OptionValue> otherOptions = new ConcurrentHashMap<>();

        @SuppressWarnings("unchecked")
        private void handleSlotOption(SlotOption<?> slotOption) {
            switch (slotOption) {
                case SlotOption.Other other -> {
                    LOG.debug("Received other slot option {}", other);
                    otherOptions.put(other.key().toLowerCase(Locale.ROOT), other.value());
                }
                case SlotOption<?> _ ->
                        knownOptions.put((Class<? extends SlotOption<?>>) slotOption.getClass(), slotOption);
            }
        }

        @SuppressWarnings("unchecked")
        private <T> T optionValue(Class<? extends SlotOption<T>> optionClass, T defaultValue) {
            SlotOption<?> currentOption = knownOptions.get(optionClass);
            return currentOption == null ? defaultValue : (T) currentOption.value();
        }

        private int team() {
            return optionValue(SlotOption.Team.class, -1);
        }

        private int startSpot() {
            return optionValue(SlotOption.StartSpot.class, -1);
        }

        private int color() {
            return optionValue(SlotOption.Color.class, -1);
        }

        private int army() {
            return optionValue(SlotOption.Army.class, -1);
        }

        private int faction() {
            return optionValue(SlotOption.Faction.class, 5);
        }

        private void resetStartSpot() {
            knownOptions.remove(SlotOption.StartSpot.class);
        }
    }
}
