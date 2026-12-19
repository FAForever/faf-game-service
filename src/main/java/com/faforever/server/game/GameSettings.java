package com.faforever.server.game;

import com.faforever.server.domain.GameValidity;
import com.faforever.server.domain.GameVictory;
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

import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Slf4j
@Dependent
class GameSettings {

    public static final int FFA_TEAM = 1;

    private final GameSettingsRepository gameSettingsHandlerRepository;

    private final GameType gameType;

    private final Map<Integer, SlotHolder> slotHolderMap = new ConcurrentHashMap<>();
    private final Map<SlotHolder.Occupied, SlotProperties> slotHolderProperties = new ConcurrentHashMap<>();

    @Getter
    private String gameTitle;
    @Getter
    private String mapFolderName;
    private GameOption.AIReplacement.Value aiReplacement = new GameOption.Unknown("");
    private GameOption.RestrictedCategories.Value restrictionsEnabled = new GameOption.Unknown("");
    private GameOption.CheatsEnabled.Value cheatsEnabled = new GameOption.Unknown("");
    private GameOption.Share.Value share = new GameOption.Unknown("");
    private GameOption.TeamSpawn.Value teamSpawn = new GameOption.Unknown("");
    private GameOption.Unranked.Value unranked = new GameOption.Unknown("");
    private GameOption.RevealCivilians.Value revealCivilians = new GameOption.Unknown("");
    private GameOption.TeamLock.Value teamLock = new GameOption.Unknown("");
    private GameOption.FogOfWar.Value fogOfWar = new GameOption.Unknown("");
    private GameOption.GameSpeed.Value gameSpeed = new GameOption.Unknown("");
    private GameOption.PrebuiltUnits.Value prebuildUnits = new GameOption.Unknown("");
    private GameOption.Victory.Value victory = new GameOption.Unknown("");
    private GameOption.NoRushOption.Value noRush = new GameOption.Unknown("");
    private GameOption.Difficulty.Value difficulty = new GameOption.Unknown("");
    private GameOption.Expansion.Value expansion = new GameOption.Unknown("");
    private Set<SimMod> simMods = Set.of();
    private final Map<String, OptionValue> otherOptions = new ConcurrentHashMap<>();

    GameSettings(GameSettingsRepository gameSettingsHandlerRepository, GameSetup gameSetup) {
        this.gameSettingsHandlerRepository = gameSettingsHandlerRepository;
        this.gameType = gameSetup.details().gameType();
        this.gameTitle = gameSetup.title();
        this.mapFolderName = gameSetup.mapName();
    }

    void processGameSetting(GPGMessage.Client.GameSetting gameSetting) {
        switch (gameSetting) {
            case GPGMessage.AIOption aiOption -> handleAIOption(aiOption);
            case GPGMessage.PlayerOption playerOption -> handlePlayerOption(playerOption);
            case GameOption gameOption -> handleGameOption(gameOption);
            case GPGMessage.ClearSlot(int slot) -> clearSlot(slot);
            case GPGMessage.GameMods.Uids(Collection<String> uids) -> setSimMods(uids);
            case GPGMessage.GameMods.Activated(int count) -> {
                if (count == 0) {
                    clearSimMods();
                }
            }
        }
    }

    private void handleGameOption(GameOption gameOption) {
        switch (gameOption) {
            case GameOption.Unranked(GameOption.Unranked.Value value) -> unranked = value;
            case GameOption.Share(GameOption.Share.Value value) -> share = value;
            case GameOption.CheatsEnabled(GameOption.CheatsEnabled.Value value) -> cheatsEnabled = value;
            case GameOption.RestrictedCategories(GameOption.RestrictedCategories.Value value) ->
                    restrictionsEnabled = value;
            case GameOption.AIReplacement(GameOption.AIReplacement.Value value) -> aiReplacement = value;
            case GameOption.ScenarioFile(Path value) -> mapFolderName = value.getName(1).toString();
            case GameOption.FogOfWar(GameOption.FogOfWar.Value value) -> fogOfWar = value;
            case GameOption.GameSpeed(GameOption.GameSpeed.Value value) -> gameSpeed = value;
            case GameOption.NoRushOption(GameOption.NoRushOption.Value value) -> noRush = value;
            case GameOption.PrebuiltUnits(GameOption.PrebuiltUnits.Value value) -> prebuildUnits = value;
            case GameOption.TeamLock(GameOption.TeamLock.Value value) -> teamLock = value;
            case GameOption.Victory(GameOption.Victory.Value value) -> victory = value;
            case GameOption.Slots(int value) -> {
                slotHolderMap.keySet().stream().filter(slot -> slot > value).forEach(this::clearSlot);
                slotHolderMap.keySet().removeIf(slot -> slot > value);
                IntStream.range(1, value + 1)
                         .forEach(slot -> slotHolderMap.putIfAbsent(slot, SlotHolder.Empty.INSTANCE));
            }
            case GameOption.Title(String value) -> gameTitle = value;
            case GameOption.RevealCivilians(GameOption.RevealCivilians.Value value) -> revealCivilians = value;
            case GameOption.TeamSpawn(GameOption.TeamSpawn.Value value) -> teamSpawn = value;
            case GameOption.Difficulty(GameOption.Difficulty.Value value) -> difficulty = value;
            case GameOption.Expansion(GameOption.Expansion.Value value) -> expansion = value;
            case GameOption.Other(String key, OptionValue value) -> {
                LOG.debug("Received other game option {}: {}", key, value);
                otherOptions.put(key, value);
            }
        }
    }

    private void handlePlayerOption(GPGMessage.PlayerOption playerOption) {
        SlotHolder.Player slotHolder = new SlotHolder.Player(playerOption.playerId());
        handleSlotOption(playerOption.option(), slotHolder);
    }

    private void handleAIOption(GPGMessage.AIOption aiOption) {
        SlotHolder.AI slotHolder = new SlotHolder.AI(aiOption.aiName());
        handleSlotOption(aiOption.option(), slotHolder);
    }

    private void handleSlotOption(SlotOption option, SlotHolder.Occupied slotHolder) {
        if (option instanceof SlotOption.Slot(int value)) {
            SlotProperties currentProperties = slotHolderProperties.get(slotHolder);
            if (currentProperties != null && currentProperties.getSlot() != value) {
                slotHolderMap.replace(currentProperties.getSlot(), slotHolder, SlotHolder.Empty.INSTANCE);
            }

            if (value > 0) {
                if (value <= slotHolderMap.size()) {
                    SlotHolder previousSlotHolder = slotHolderMap.put(value, slotHolder);
                    if (previousSlotHolder instanceof SlotHolder.AI aiHolder) {
                        slotHolderProperties.remove(aiHolder);
                    }
                } else {
                    LOG.warn("Slot option received outside bounds set by Slots: {} {}", slotHolder, option);
                }
            }
        }

        slotHolderProperties.computeIfAbsent(slotHolder, _ -> new SlotProperties()).handleSlotOption(option);
    }

    private void clearSlot(int slot) {
        SlotHolder previousSlotHolder = slotHolderMap.replace(slot, SlotHolder.Empty.INSTANCE);
        if (previousSlotHolder instanceof SlotHolder.AI aiHolder) {
            slotHolderProperties.remove(aiHolder);
        }
    }

    private void setSimMods(Collection<String> simMods) {
        this.simMods = simMods.stream()
                              .map(gameSettingsHandlerRepository::findMod)
                              .collect(Collectors.toSet());
    }

    private void clearSimMods() {
        simMods = Set.of();
    }

    void removePlayer(int playerId) {
        SlotHolder.Player slotHolder = new SlotHolder.Player(playerId);
        SlotProperties removedSlotProperties = slotHolderProperties.remove(slotHolder);
        if (removedSlotProperties == null) {
            LOG.warn("Removed player with no slot properties");
            return;
        }
        slotHolderMap.replace(removedSlotProperties.getSlot(), slotHolder, SlotHolder.Empty.INSTANCE);
    }

    Map<Integer, Set<Integer>> getTeamPlayerMap() {
        Map<Integer, Set<Integer>> map = new HashMap<>();
        slotHolderProperties.forEach((key, value) -> {
            if (key instanceof SlotHolder.Player(int playerId)) {
                map.computeIfAbsent(value.getTeamIndex(), _ -> new HashSet<>()).add(playerId);
            }
        });
        return map;
    }

    int getNumSlots() {
        return slotHolderMap.size();
    }

    public Map<String, String> getSimMods() {
        return simMods.stream().collect(Collectors.toMap(SimMod::uid, SimMod::name));
    }

    GameSnapshot.Settings snapshot() {
        // GameOption.of never parses a known key as Other, so the other options can't replace a known one
        Map<String, String> options = new HashMap<>();
        otherOptions.forEach((key, value) -> options.put(key, value.strValue()));
        options.put("AIReplacement", optionValue(aiReplacement));
        options.put("RestrictedCategories", optionValue(restrictionsEnabled));
        options.put("CheatsEnabled", optionValue(cheatsEnabled));
        options.put("Share", optionValue(share));
        options.put("Unranked", optionValue(unranked));
        options.put("TeamLock", optionValue(teamLock));
        options.put("FogOfWar", optionValue(fogOfWar));
        options.put("GameSpeed", optionValue(gameSpeed));
        options.put("PrebuiltUnits", optionValue(prebuildUnits));
        options.put("Victory", optionValue(victory));
        options.put("NoRushOption", optionValue(noRush));
        options.put("TeamSpawn", optionValue(teamSpawn));
        options.put("RevealCivilians", optionValue(revealCivilians));
        options.put("Difficulty", optionValue(difficulty));
        options.put("Expansion", optionValue(expansion));
        List<GameSnapshot.Slot> slots = slotHolderMap.entrySet()
                                                     .stream()
                                                     .map(entry -> new GameSnapshot.Slot(entry.getKey(),
                                                                                         GameSnapshot.Holder.of(
                                                                                                 entry.getValue())))
                                                     .sorted(Comparator.comparingInt(GameSnapshot.Slot::slot))
                                                     .toList();
        List<GameSnapshot.Occupant> occupants = slotHolderProperties.entrySet().stream().map(entry -> {
            SlotProperties properties = entry.getValue();
            return new GameSnapshot.Occupant(GameSnapshot.Holder.of(entry.getKey()), properties.getSlot(),
                                             properties.getTeamIndex(), properties.getColorIndex(),
                                             properties.getArmy(), properties.getFactionIndex());
        }).toList();
        List<GameSnapshot.Mod> mods = simMods.stream().map(GameSnapshot.Mod::of).toList();
        return new GameSnapshot.Settings(gameTitle, mapFolderName, options, slots, occupants, mods);
    }

    void restore(GameSnapshot.Settings settings) {
        gameTitle = settings.title();
        mapFolderName = settings.mapFolderName();
        otherOptions.clear();
        settings.options()
                .forEach(
                        (key, value) -> handleGameOption(GameOption.of(new KeyValue(key, new OptionValue.Str(value)))));

        slotHolderMap.clear();
        settings.slots().forEach(slot -> slotHolderMap.put(slot.slot(), slot.holder().toSlotHolder()));

        slotHolderProperties.clear();
        settings.occupants().forEach(occupant -> {
            if (!(occupant.holder().toSlotHolder() instanceof SlotHolder.Occupied slotHolder)) {
                LOG.warn("Ignoring slot options without a player or AI: {}", occupant);
                return;
            }
            SlotProperties properties = new SlotProperties();
            properties.handleSlotOption(new SlotOption.Slot(occupant.slot()));
            properties.handleSlotOption(new SlotOption.Team(occupant.team()));
            properties.handleSlotOption(new SlotOption.Color(occupant.color()));
            properties.handleSlotOption(new SlotOption.Army(occupant.army()));
            properties.handleSlotOption(new SlotOption.Faction(occupant.faction()));
            slotHolderProperties.put(slotHolder, properties);
        });

        simMods = settings.simMods().stream().map(GameSnapshot.Mod::toSimMod).collect(Collectors.toSet());
    }

    private static String optionValue(Object value) {
        return switch (value) {
            case GameOption.Unknown(String unknown) -> unknown;
            case GameOption.NoRushOption.On(int minutes) -> Integer.toString(minutes);
            case GameOption.NoRushOption.Off _ -> "off";
            // Share option values are the names without underscores
            case GameOption.Share.Known share -> share.name().replace("_", "");
            case Enum<?> known -> known.name();
            default -> throw new IllegalArgumentException("Unknown game option value " + value);
        };
    }

    GameLaunchStats computeLaunchStats() {
        FAFMap map = gameSettingsHandlerRepository.findMap(mapFolderName);
        GameValidity validity = computePrelaunchValidity(map);
        GameVictory victory = switch (this.victory) {
            case GameOption.Victory.Known.DEMORALIZATION -> GameVictory.DEMORALIZATION;
            case GameOption.Victory.Known.DOMINATION -> GameVictory.DOMINATION;
            case GameOption.Victory.Known.DECAPITATION -> GameVictory.DECAPITATION;
            case GameOption.Victory.Known.SANDBOX -> GameVictory.SANDBOX;
            case GameOption.Victory.Known.ERADICATION -> GameVictory.ERADICATION;
            case GameOption.Unknown(String unknown) -> {
                LOG.warn("Unknown victory set {}. Saving as sandbox instead", unknown);
                yield GameVictory.SANDBOX;
            }
        };

        return new GameLaunchStats(gameTitle, map, validity, victory, getGamePlayerStats());
    }

    Set<GamePlayerStats> getGamePlayerStats() {
        return slotHolderMap.values()
                            .stream()
                            .filter(SlotHolder.Occupied.class::isInstance)
                            .map(SlotHolder.Occupied.class::cast)
                            .map(slotHolder -> {
                                SlotProperties slotProperties = slotHolderProperties.get(slotHolder);
                                if (slotProperties == null) {
                                    return null;
                                }
                                return new GamePlayerStats(slotHolder, slotProperties.getFactionIndex(),
                                                           slotProperties.getColorIndex(),
                                                           slotProperties.getTeamIndex(),
                                                           slotProperties.getArmy(),
                                                           slotProperties.getSlot());
                            })
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet());
    }

    private GameValidity computePrelaunchValidity(FAFMap map) {
        if (!simMods.stream().allMatch(SimMod::ranked)) {
            return GameValidity.BAD_MOD;
        }

        if (slotHolderMap.values().stream().anyMatch(slotHolder -> slotHolder instanceof SlotHolder.AI)) {
            return GameValidity.HAS_AI_PLAYERS;
        }

        Map<Integer, Long> teamSizeMap = slotHolderMap.values()
                                                      .stream()
                                                      .filter(SlotHolder.Occupied.class::isInstance)
                                                      .map(SlotHolder.Occupied.class::cast)
                                                      .map(slotHolderProperties::get)
                                                      .filter(Objects::nonNull)
                                                      .collect(Collectors.groupingBy(SlotProperties::getTeamIndex,
                                                                                     Collectors.counting()));
        if (teamSizeMap.size() > 2 || teamSizeMap.getOrDefault(FFA_TEAM, 0L) > 2) {
            return GameValidity.MULTI_TEAM;
        }

        if (aiReplacement != GameOption.TrueFalse.FALSE) {
            return GameValidity.HAS_AI_PLAYERS;
        }

        if (fogOfWar != GameOption.FogOfWar.Known.EXPLORED) {
            return GameValidity.NO_FOG_OF_WAR;
        }

        if (cheatsEnabled != GameOption.TrueFalse.FALSE || gameSpeed != GameOption.GameSpeed.Known.NORMAL) {
            return GameValidity.CHEATS_ENABLED;
        }

        if (prebuildUnits != GameOption.TrueFalse.FALSE) {
            return GameValidity.PREBUILT_ENABLED;
        }

        if (!(noRush instanceof GameOption.NoRushOption.Off)) {
            return GameValidity.NORUSH_ENABLED;
        }

        if (restrictionsEnabled != GameOption.TrueFalse.FALSE) {
            return GameValidity.BAD_UNIT_RESTRICTIONS;
        }

        if (teamLock != GameOption.TeamLock.Known.LOCKED) {
            return GameValidity.UNLOCKED_TEAMS;
        }

        if (unranked != GameOption.TrueFalse.FALSE) {
            return GameValidity.HOST_SET_UNRANKED;
        }

        return gameType == GameType.PlayerControlled.COOP ?
               computeCoopValidity() :
               computeNonCoopValidity(map, teamSizeMap);
    }

    private GameValidity computeNonCoopValidity(FAFMap map, Map<Integer, Long> teamSizeMap) {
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

        if (!Set.<GameOption.Victory.Value>of(GameOption.Victory.Known.DECAPITATION,
                                              GameOption.Victory.Known.DEMORALIZATION).contains(victory) ||
            !Set.<GameOption.Share.Value>of(GameOption.Share.Known.SHARE_UNTIL_DEATH, GameOption.Share.Known.FULL_SHARE,
                                            GameOption.Share.Known.PARTIAL_SHARE).contains(share)) {
            return GameValidity.WRONG_VICTORY_CONDITION;
        }

        if (!map.ranked()) {
            return GameValidity.BAD_MAP;
        }

        return GameValidity.VALID;
    }

    private GameValidity computeCoopValidity() {
        if (victory != GameOption.Victory.Known.SANDBOX) {
            return GameValidity.WRONG_VICTORY_CONDITION;
        }

        if (teamSpawn != GameOption.TeamSpawn.Known.FIXED) {
            return GameValidity.SPAWN_NOT_FIXED;
        }

        if (revealCivilians != GameOption.TrueFalse.FALSE) {
            return GameValidity.CIVILIANS_REVEALED;
        }

        if (difficulty != GameOption.Difficulty.Known.HARD) {
            return GameValidity.WRONG_DIFFICULTY;
        }

        if (expansion != GameOption.TrueFalse.TRUE) {
            return GameValidity.EXPANSION_DISABLED;
        }

        return GameValidity.COOP_NOT_RANKED;
    }

    @Getter
    private static class SlotProperties {
        private int teamIndex = -1;
        private int colorIndex = -1;
        private int slot = -1;
        private int army = -1;
        private int factionIndex = 5;
        private final Map<String, OptionValue> otherOptions = new ConcurrentHashMap<>();

        void handleSlotOption(SlotOption slotProperty) {
            switch (slotProperty) {
                case SlotOption.Slot(int value) -> slot = value;
                case SlotOption.Faction(int value) -> factionIndex = value;
                case SlotOption.Team(int value) -> teamIndex = value;
                case SlotOption.Color(int value) -> colorIndex = value;
                case SlotOption.Army(int value) -> army = value;
                case SlotOption.Other other -> LOG.debug("Received other slot option {}", other);
            }
        }
    }
}
