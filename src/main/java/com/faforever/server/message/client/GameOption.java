package com.faforever.server.message.client;

import com.faforever.server.jackson.EnumeratedValueDeserializer;
import com.faforever.server.jackson.GameOptionDeserializer;
import com.faforever.server.jackson.KeyNames;
import com.faforever.server.jackson.KeyedOptionSerializer;
import com.faforever.server.message.client.dto.KeyedOption;
import com.faforever.server.message.client.dto.OptionValue;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonSerialize;

/// A `GameOption` GPGNet message, read and written as `[key, value]`. [GameOptionDeserializer] matches the key with
/// the [KeyNames] case-insensitively, keeping every other key as [Other], and [EnumeratedValueDeserializer] matches
/// the known values.
@KeyNames(other = GameOption.Other.class, value = {
        @KeyNames.Key(value = GameOption.ScenarioFile.class, name = GameOption.ScenarioFile.KEY),
        @KeyNames.Key(value = GameOption.Title.class, name = GameOption.Title.KEY),
        @KeyNames.Key(value = GameOption.Slots.class, name = GameOption.Slots.KEY),
        @KeyNames.Key(value = GameOption.Victory.class, name = GameOption.Victory.KEY),
        @KeyNames.Key(value = GameOption.Unranked.class, name = GameOption.Unranked.KEY),
        @KeyNames.Key(value = GameOption.RestrictedCategories.class, name = GameOption.RestrictedCategories.KEY),
        @KeyNames.Key(value = GameOption.AIReplacement.class, name = GameOption.AIReplacement.KEY),
        @KeyNames.Key(value = GameOption.CheatsEnabled.class, name = GameOption.CheatsEnabled.KEY),
        @KeyNames.Key(value = GameOption.FogOfWar.class, name = GameOption.FogOfWar.KEY),
        @KeyNames.Key(value = GameOption.TeamLock.class, name = GameOption.TeamLock.KEY),
        @KeyNames.Key(value = GameOption.GameSpeed.class, name = GameOption.GameSpeed.KEY),
        @KeyNames.Key(value = GameOption.PrebuiltUnits.class, name = GameOption.PrebuiltUnits.KEY),
        @KeyNames.Key(value = GameOption.RevealCivilians.class, name = GameOption.RevealCivilians.KEY),
        @KeyNames.Key(value = GameOption.Expansion.class, name = GameOption.Expansion.KEY),
        @KeyNames.Key(value = GameOption.Difficulty.class, name = GameOption.Difficulty.KEY),
        @KeyNames.Key(value = GameOption.NoRushOption.class, name = GameOption.NoRushOption.KEY),
        @KeyNames.Key(value = GameOption.Share.class, name = GameOption.Share.KEY),
        @KeyNames.Key(value = GameOption.TeamSpawn.class, name = GameOption.TeamSpawn.KEY)
})
@JsonSerialize(using = KeyedOptionSerializer.class)
@JsonDeserialize(using = GameOptionDeserializer.class)
public sealed interface GameOption<T> extends GPGMessage.Client.GameSetting, KeyedOption<T> {

    String COMMAND = "GameOption";

    @Override
    default String command() {
        return COMMAND;
    }

    /// @param value the scenario file path the game sends, `/maps/<folder>/<folder>_scenario.lua`
    record ScenarioFile(String value) implements GameOption<String> {
        public static final String KEY = "ScenarioFile";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Title(String value) implements GameOption<String> {
        public static final String KEY = "Title";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Slots(Integer value) implements GameOption<Integer> {
        public static final String KEY = "Slots";

        @Override
        public String key() {
            return KEY;
        }
    }

    record Victory(Value value) implements Enumerated<Victory.Value> {
        public static final String KEY = "Victory";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}

        public enum Known implements Value {
            DEMORALIZATION, DOMINATION, ERADICATION, SANDBOX, DECAPITATION
        }
    }

    record Unranked(Value value) implements Enumerated<Unranked.Value> {
        public static final String KEY = "Unranked";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}
    }

    record RestrictedCategories(Value value) implements Enumerated<RestrictedCategories.Value> {
        public static final String KEY = "RestrictedCategories";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}
    }

    record AIReplacement(Value value) implements Enumerated<AIReplacement.Value> {
        public static final String KEY = "AIReplacement";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}
    }

    record CheatsEnabled(Value value) implements Enumerated<CheatsEnabled.Value> {
        public static final String KEY = "CheatsEnabled";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}
    }

    record FogOfWar(Value value) implements Enumerated<FogOfWar.Value> {
        public static final String KEY = "FogOfWar";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}

        public enum Known implements Value {
            NONE, EXPLORED
        }
    }

    record TeamLock(Value value) implements Enumerated<TeamLock.Value> {
        public static final String KEY = "TeamLock";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}

        public enum Known implements Value {
            LOCKED, UNLOCKED
        }
    }

    record GameSpeed(Value value) implements Enumerated<GameSpeed.Value> {
        public static final String KEY = "GameSpeed";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}

        public enum Known implements Value {
            NORMAL, FAST, ADJUSTABLE
        }
    }

    record PrebuiltUnits(Value value) implements Enumerated<PrebuiltUnits.Value> {
        public static final String KEY = "PrebuiltUnits";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}
    }

    record RevealCivilians(Value value) implements Enumerated<RevealCivilians.Value> {
        public static final String KEY = "RevealCivilians";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}
    }

    record Expansion(Value value) implements Enumerated<Expansion.Value> {
        public static final String KEY = "Expansion";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}
    }

    record Difficulty(Value value) implements Enumerated<Difficulty.Value> {
        public static final String KEY = "Difficulty";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}

        /// The game sends the difficulty as its name or as its level.
        public enum Known implements Value {
            @JsonAlias("1")
            EASY,
            @JsonAlias("2")
            NORMAL,
            @JsonAlias("3")
            HARD
        }
    }

    /// @param value the no-rush time; 0 when off
    record NoRushOption(Value value) implements Enumerated<NoRushOption.Value> {
        public static final String KEY = "NoRushOption";

        @Override
        public String key() {
            return KEY;
        }

        @JsonDeserialize()
        public sealed interface Value extends Enumerated.Value {

            /// The lobby sends "Off" when disabled; the server treats it the same as 0.
            @JsonCreator
            static Value of(OptionValue value) {
                return switch (value) {
                    case OptionValue.Str(String strValue) when strValue.equalsIgnoreCase("off") -> Off.INSTANCE;
                    case OptionValue.Str(String strValue) -> {
                        try {
                            yield new On(Integer.parseInt(strValue));
                        } catch (NumberFormatException _) {
                            yield new Unknown(strValue);
                        }
                    }
                    case OptionValue.Int(int intValue) when intValue == 0 -> Off.INSTANCE;
                    case OptionValue.Int(int intValue) -> new On(intValue);
                };
            }
        }

        public record On(
                @JsonValue
                int value
        ) implements Value {}

        public static final class Off implements Value {

            public static final Off INSTANCE = new Off();

            private Off() {}

            @JsonValue
            String value() {
                return "Off";
            }
        }
    }

    record Share(Value value) implements Enumerated<Share.Value> {
        public static final String KEY = "Share";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}

        public enum Known implements Value {
            @JsonProperty("FullShare")
            FULL_SHARE,
            @JsonProperty("ShareUntilDeath")
            SHARE_UNTIL_DEATH,
            @JsonProperty("PartialShare")
            PARTIAL_SHARE,
            @JsonProperty("TransferToKiller")
            TRANSFER_TO_KILLER,
            @JsonProperty("Defectors")
            DEFECTORS,
            @JsonProperty("CivilianDesert")
            CIVILIAN_DESERT
        }
    }

    record TeamSpawn(Value value) implements Enumerated<TeamSpawn.Value> {
        public static final String KEY = "TeamSpawn";

        @Override
        public String key() {
            return KEY;
        }

        public sealed interface Value extends Enumerated.Value {}

        public enum Known implements Value {
            FIXED, RANDOM, BALANCED, BALANCED_FLEX, RANDOM_REVEAL, BALANCED_REVEAL, BALANCED_REVEAL_MIRRORED,
            BALANCED_FLEX_REVEAL
        }
    }

    enum TrueFalse implements CheatsEnabled.Value, AIReplacement.Value, PrebuiltUnits.Value, RestrictedCategories.Value,
            Unranked.Value, RevealCivilians.Value, Expansion.Value {
        @JsonAlias({"on", "yes", "1"})
        TRUE,
        @JsonAlias({"off", "no", "0"})
        FALSE
    }

    sealed interface Enumerated<T extends Enumerated.Value> extends GameOption<T> {
        @JsonDeserialize(using = EnumeratedValueDeserializer.class)
        sealed interface Value {}
    }

    record Unknown(
            @JsonValue
            String value
    )
            implements PrebuiltUnits.Value, GameSpeed.Value, TeamLock.Value, Victory.Value, Unranked.Value, Share.Value,
            FogOfWar.Value, CheatsEnabled.Value, RestrictedCategories.Value, AIReplacement.Value, NoRushOption.Value,
            TeamSpawn.Value, RevealCivilians.Value, Difficulty.Value, Expansion.Value {}

    record Other(
            String key,
            OptionValue value
    ) implements GameOption<OptionValue> {}
}
