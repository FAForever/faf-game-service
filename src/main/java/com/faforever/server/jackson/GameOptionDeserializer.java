package com.faforever.server.jackson;

import com.faforever.server.message.client.GameOption;
import com.faforever.server.message.client.dto.OptionValue;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import static java.util.Map.entry;

/// Reads the known values case-insensitively; a value that matches none is kept as [GameOption.Unknown].
public class GameOptionDeserializer extends KeyedOptionDeserializer<GameOption<?>> {

    private static final Set<String> TRUE_VALUES = caseInsensitive("true", "on", "yes", "1");
    private static final Set<String> FALSE_VALUES = caseInsensitive("false", "off", "no", "0");

    public GameOptionDeserializer() {
        super(GameOption.class, Map.ofEntries(
                entry(GameOption.ScenarioFile.KEY, value -> new GameOption.ScenarioFile(value.strValue())),
                entry(GameOption.Title.KEY, value -> new GameOption.Title(value.strValue())),
                entry(GameOption.Slots.KEY, value -> new GameOption.Slots(value.intValue())),
                entry(GameOption.Victory.KEY,
                      value -> new GameOption.Victory(knownOrUnknown(value, GameOption.Victory.Known.class))),
                entry(GameOption.FogOfWar.KEY,
                      value -> new GameOption.FogOfWar(knownOrUnknown(value, GameOption.FogOfWar.Known.class))),
                entry(GameOption.TeamLock.KEY,
                      value -> new GameOption.TeamLock(knownOrUnknown(value, GameOption.TeamLock.Known.class))),
                entry(GameOption.GameSpeed.KEY,
                      value -> new GameOption.GameSpeed(knownOrUnknown(value, GameOption.GameSpeed.Known.class))),
                entry(GameOption.TeamSpawn.KEY,
                      value -> new GameOption.TeamSpawn(knownOrUnknown(value, GameOption.TeamSpawn.Known.class))),
                entry(GameOption.Share.KEY, value -> new GameOption.Share(
                        knownOrUnknown(value, GameOption.Share.Known.class, known -> List.of(known.value())))),
                entry(GameOption.Difficulty.KEY, value -> new GameOption.Difficulty(
                        knownOrUnknown(value, GameOption.Difficulty.Known.class,
                                       known -> List.of(known.name(), Integer.toString(known.level()))))),
                entry(GameOption.NoRushOption.KEY, value -> new GameOption.NoRushOption(noRush(value))),
                entry(GameOption.Unranked.KEY, value -> new GameOption.Unranked(toggle(value))),
                entry(GameOption.CheatsEnabled.KEY, value -> new GameOption.CheatsEnabled(toggle(value))),
                entry(GameOption.PrebuiltUnits.KEY, value -> new GameOption.PrebuiltUnits(toggle(value))),
                entry(GameOption.AIReplacement.KEY, value -> new GameOption.AIReplacement(toggle(value))),
                entry(GameOption.RestrictedCategories.KEY,
                      value -> new GameOption.RestrictedCategories(toggle(value))),
                entry(GameOption.RevealCivilians.KEY, value -> new GameOption.RevealCivilians(toggle(value))),
                entry(GameOption.Expansion.KEY, value -> new GameOption.Expansion(toggle(value)))
                                             ), GameOption.Other::new);
    }

    private static Set<String> caseInsensitive(String... values) {
        Set<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(List.of(values));
        return set;
    }

    // The unchecked casts below are erased, so they rely on the registry above: each option's Value type is
    // implemented by the Known enum it is given, by TrueFalse for the toggles, and by Unknown.

    private static <T extends GameOption.Enumerated.Value, E extends Enum<E>> T knownOrUnknown(OptionValue value,
                                                                                               Class<E> knownType) {
        return knownOrUnknown(value, knownType, known -> List.of(known.name()));
    }

    @SuppressWarnings("unchecked")
    private static <T extends GameOption.Enumerated.Value, E extends Enum<E>> T knownOrUnknown(
            OptionValue value, Class<E> knownType, Function<E, List<String>> names) {
        String strValue = value.strValue();
        for (E known : EnumSet.allOf(knownType)) {
            if (names.apply(known).stream().anyMatch(strValue::equalsIgnoreCase)) {
                return (T) known;
            }
        }
        return (T) new GameOption.Unknown(strValue);
    }

    @SuppressWarnings("unchecked")
    private static <T extends GameOption.Enumerated.Value> T toggle(OptionValue value) {
        String strValue = value.strValue();
        if (TRUE_VALUES.contains(strValue)) {
            return (T) GameOption.TrueFalse.TRUE;
        }
        if (FALSE_VALUES.contains(strValue)) {
            return (T) GameOption.TrueFalse.FALSE;
        }
        return (T) new GameOption.Unknown(strValue);
    }

    private static GameOption.NoRushOption.Value noRush(OptionValue value) {
        return switch (value) {
            case OptionValue.Str(String strValue) when strValue.equalsIgnoreCase("off") ->
                    GameOption.NoRushOption.Off.INSTANCE;
            case OptionValue.Str(String strValue) -> {
                try {
                    yield new GameOption.NoRushOption.On(Integer.parseInt(strValue));
                } catch (NumberFormatException _) {
                    yield new GameOption.Unknown(strValue);
                }
            }
            case OptionValue.Int(int intValue) when intValue == 0 -> GameOption.NoRushOption.Off.INSTANCE;
            case OptionValue.Int(int intValue) -> new GameOption.NoRushOption.On(intValue);
        };
    }
}
