package com.faforever.server.message.client;

import com.faforever.server.message.client.dto.KeyValue;
import com.faforever.server.message.client.dto.OptionValue;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Locale;

@JsonFormat(shape = JsonFormat.Shape.ARRAY)
public sealed interface GameOption<T> extends GPGMessage.Client.GameSetting {

    String COMMAND = "GameOption";

    T value();

    @Override
    default String command() {
        return COMMAND;
    }

    String key();

    @JsonCreator
    static GameOption<?> of(KeyValue keyValue) {
        final OptionValue value = keyValue.value();
        return switch (keyValue.key().toLowerCase(Locale.ROOT)) {
            case Title.KEY -> new Title(value.strValue());
            case Victory.KEY -> Victory.of(value.strValue());
            case Unranked.KEY -> Unranked.of(value.strValue());
            case TeamLock.KEY -> TeamLock.of(value.strValue());
            case GameSpeed.KEY -> GameSpeed.of(value.strValue());
            case PrebuiltUnits.KEY -> PrebuiltUnits.of(value.strValue());
            case CheatsEnabled.KEY -> CheatsEnabled.of(value.strValue());
            case FogOfWar.KEY -> FogOfWar.of(value.strValue());
            case NoRushOption.KEY -> NoRushOption.of(value);
            case Share.KEY -> Share.of(value.strValue());
            case RestrictedCategories.KEY -> RestrictedCategories.of(value.strValue());
            case AIReplacement.KEY -> AIReplacement.of(value.strValue());
            case ScenarioFile.KEY -> new ScenarioFile(Path.of(value.strValue()));
            case Slots.KEY -> new Slots(value.intValue());
            case RevealCivilians.KEY -> RevealCivilians.of(value.strValue());
            case TeamSpawn.KEY -> TeamSpawn.of(value.strValue());
            case Difficulty.KEY -> Difficulty.of(value.strValue());
            case Expansion.KEY -> Expansion.of(value.strValue());
            default -> new Other(keyValue.key(), value);
        };
    }

    record ScenarioFile(Path value) implements GameOption<Path> {
        public static final String KEY = "scenariofile";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Victory(Value value) implements GameOption<Victory.Value> {
        public static final String KEY = "victory";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        public enum Known implements Value {
            DEMORALIZATION, DOMINATION, ERADICATION, SANDBOX, DECAPITATION
        }

        static Victory of(String value) {
            return new Victory(findValueOrUnknown(value, Known.class));
        }
    }

    record Unranked(Value value) implements GameOption<Unranked.Value> {
        public static final String KEY = "unranked";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        static Unranked of(String value) {
            Boolean enabled = parseToggle(value);
            return new Unranked(enabled == null ? new Unknown(value) : enabled ? TrueFalse.TRUE : TrueFalse.FALSE);
        }
    }

    record RestrictedCategories(Value value) implements GameOption<RestrictedCategories.Value> {
        public static final String KEY = "restrictedcategories";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        static RestrictedCategories of(String value) {
            Boolean enabled = parseToggle(value);
            return new RestrictedCategories(
                    enabled == null ? new Unknown(value) : enabled ? TrueFalse.TRUE : TrueFalse.FALSE);
        }
    }

    record AIReplacement(Value value) implements GameOption<AIReplacement.Value> {
        public static final String KEY = "aireplacement";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        static AIReplacement of(String value) {
            Boolean enabled = parseToggle(value);
            return new AIReplacement(enabled == null ? new Unknown(value) : enabled ? TrueFalse.TRUE : TrueFalse.FALSE);
        }
    }

    record CheatsEnabled(Value value) implements GameOption<CheatsEnabled.Value> {
        public static final String KEY = "cheatsenabled";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        static CheatsEnabled of(String value) {
            Boolean enabled = parseToggle(value);
            return new CheatsEnabled(enabled == null ? new Unknown(value) : enabled ? TrueFalse.TRUE : TrueFalse.FALSE);
        }
    }

    record FogOfWar(Value value) implements GameOption<FogOfWar.Value> {
        public static final String KEY = "fogofwar";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        public enum Known implements Value {
            NONE, EXPLORED
        }

        static FogOfWar of(String value) {
            return new FogOfWar(findValueOrUnknown(value, FogOfWar.Known.class));
        }
    }

    record TeamLock(Value value) implements GameOption<TeamLock.Value> {
        public static final String KEY = "teamlock";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        public enum Known implements Value {
            LOCKED, UNLOCKED
        }

        static TeamLock of(String value) {
            return new TeamLock(findValueOrUnknown(value, TeamLock.Known.class));
        }
    }

    record GameSpeed(Value value) implements GameOption<GameSpeed.Value> {
        public static final String KEY = "gamespeed";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        public enum Known implements Value {
            NORMAL, FAST, ADJUSTABLE
        }

        static GameSpeed of(String value) {
            return new GameSpeed(findValueOrUnknown(value, GameSpeed.Known.class));
        }
    }

    record PrebuiltUnits(Value value) implements GameOption<PrebuiltUnits.Value> {
        public static final String KEY = "prebuiltunits";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        static PrebuiltUnits of(String value) {
            Boolean enabled = parseToggle(value);
            return new PrebuiltUnits(enabled == null ? new Unknown(value) : enabled ? TrueFalse.TRUE : TrueFalse.FALSE);
        }
    }

    record RevealCivilians(Value value) implements GameOption<RevealCivilians.Value> {
        public static final String KEY = "revealcivilians";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        static RevealCivilians of(String value) {
            Boolean enabled = parseToggle(value);
            return new RevealCivilians(
                    enabled == null ? new Unknown(value) : enabled ? TrueFalse.TRUE : TrueFalse.FALSE);
        }
    }

    record Expansion(Value value) implements GameOption<Expansion.Value> {
        public static final String KEY = "expansion";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        static Expansion of(String value) {
            Boolean enabled = parseToggle(value);
            return new Expansion(enabled == null ? new Unknown(value) : enabled ? TrueFalse.TRUE : TrueFalse.FALSE);
        }
    }

    record Difficulty(Value value) implements GameOption<Difficulty.Value> {
        public static final String KEY = "difficulty";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        public enum Known implements Value {
            EASY, NORMAL, HARD
        }

        static Difficulty of(String value) {
            return new Difficulty(switch (value.toLowerCase(Locale.ROOT)) {
                case "1", "easy" -> Known.EASY;
                case "2", "normal" -> Known.NORMAL;
                case "3", "hard" -> Known.HARD;
                default -> new Unknown(value);
            });
        }
    }

    /// @param value the no-rush time; 0 when off
    record NoRushOption(Value value) implements GameOption<NoRushOption.Value> {
        public static final String KEY = "norushoption";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        public record On(int value) implements Value {}

        public static final class Off implements Value {

            public static final Off INSTANCE = new Off();

            private Off() {}
        }

        static NoRushOption of(OptionValue value) {
            // The lobby sends "Off" when disabled; the server treats it the same as 0
            return new NoRushOption(switch (value) {
                case OptionValue.Str(String strValue) when strValue.equalsIgnoreCase("off") -> Off.INSTANCE;
                case OptionValue.Str(String strValue) -> {
                    try {
                        yield new On(Integer.parseInt(strValue));
                    } catch (NumberFormatException e) {
                        yield new Unknown(strValue);
                    }
                }
                case OptionValue.Int(int intValue) when intValue == 0 -> Off.INSTANCE;
                case OptionValue.Int(int intValue) -> new On(intValue);
            });
        }
    }

    record Title(String value) implements GameOption<String> {
        public static final String KEY = "title";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Slots(Integer value) implements GameOption<Integer> {
        public static final String KEY = "slots";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Share(Value value) implements GameOption<Share.Value> {
        public static final String KEY = "share";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        public enum Known implements Value {
            FULL_SHARE, SHARE_UNTIL_DEATH, PARTIAL_SHARE, TRANSFER_TO_KILLER, DEFECTORS, CIVILIAN_DESERT
        }

        static Share of(String value) {
            return new Share(switch (value.toLowerCase(Locale.ROOT)) {
                case "fullshare" -> Known.FULL_SHARE;
                case "shareuntildeath" -> Known.SHARE_UNTIL_DEATH;
                case "partialshare" -> Known.PARTIAL_SHARE;
                case "transfertokiller" -> Known.TRANSFER_TO_KILLER;
                case "defectors" -> Known.DEFECTORS;
                case "civiliandesert" -> Known.CIVILIAN_DESERT;
                default -> new Unknown(value);
            });
        }
    }

    record TeamSpawn(Value value) implements GameOption<TeamSpawn.Value> {
        public static final String KEY = "teamspawn";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value {}

        public enum Known implements Value {
            FIXED, RANDOM, BALANCED, BALANCED_FLEX, RANDOM_REVEAL, BALANCED_REVEAL, BALANCED_REVEAL_MIRRORED,
            BALANCED_FLEX_REVEAL
        }

        static TeamSpawn of(String value) {
            return new TeamSpawn(findValueOrUnknown(value, Known.class));
        }
    }

    enum TrueFalse implements CheatsEnabled.Value, AIReplacement.Value, PrebuiltUnits.Value, RestrictedCategories.Value,
            Unranked.Value, RevealCivilians.Value, Expansion.Value {
        TRUE, FALSE
    }

    record Unknown(String value)
            implements PrebuiltUnits.Value, GameSpeed.Value, TeamLock.Value, Victory.Value, Unranked.Value, Share.Value,
            FogOfWar.Value, CheatsEnabled.Value, RestrictedCategories.Value, AIReplacement.Value, NoRushOption.Value,
            TeamSpawn.Value, RevealCivilians.Value, Difficulty.Value, Expansion.Value {}

    record Other(
            String key,
            OptionValue value
    ) implements GameOption<OptionValue> {}

    private static @Nullable Boolean parseToggle(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "true", "on", "yes", "1" -> true;
            case "false", "off", "no", "0" -> false;
            default -> null;
        };
    }

    @SuppressWarnings("unchecked")
    private static <T, E extends Enum<E>> T findValueOrUnknown(String value, Class<E> enumClass) {
        try {
            return (T) Enum.valueOf(enumClass, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException _) {
            return (T) new Unknown(value);
        }
    }
}
