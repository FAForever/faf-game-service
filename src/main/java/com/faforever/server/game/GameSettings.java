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
import com.faforever.server.message.client.dto.OptionValue;
import com.faforever.server.message.client.dto.SlotOption;
import jakarta.enterprise.context.Dependent;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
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
    private GameOption.Unranked.Value unranked = new GameOption.Unknown("");
    private GameOption.TeamLock.Value teamLock = new GameOption.Unknown("");
    private GameOption.FogOfWar.Value fogOfWar = new GameOption.Unknown("");
    private GameOption.GameSpeed.Value gameSpeed = new GameOption.Unknown("");
    private GameOption.PrebuiltUnits.Value prebuildUnits = new GameOption.Unknown("");
    private GameOption.Victory.Value victory = new GameOption.Unknown("");
    private GameOption.NoRushOption.Value noRush = new GameOption.Unknown("");
    private Set<SimMod> simMods = Set.of();

    GameSettings(GameSettingsRepository gameSettingsHandlerRepository, GameSetup gameSetup) {
        this.gameSettingsHandlerRepository = gameSettingsHandlerRepository;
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
            case GameOption.Other other -> LOG.debug("Received other game option {}", other);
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

    GameLaunchStats createGameStats() {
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

        if (Set.copyOf(teamSizeMap.values()).size() != 1) {
            return GameValidity.UNEVEN_TEAMS_NOT_RANKED;
        }

        long numPlayers = teamSizeMap.values().stream().mapToLong(Long::longValue).sum();
        if (numPlayers < 2) {
            return GameValidity.SINGLE_PLAYER;
        }

        if (numPlayers > 2 && teamSizeMap.containsKey(FFA_TEAM)) {
            return GameValidity.FFA_NOT_RANKED;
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
