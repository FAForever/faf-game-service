package com.faforever.server.jackson;

import com.faforever.server.message.client.GameOption;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ValueDeserializer;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Stream;

/// Reads a [GameOption.Enumerated.Value], sent as a string or an int, as a constant of an enum its value type
/// permits, matching its name, or its [JsonProperty] name, and its [JsonAlias] aliases case-insensitively. Any other
/// value is kept as [GameOption.Unknown].
///
/// Jackson's own enum deserializer is not used, as it reads a number it doesn't know as the constant's ordinal.
public class EnumeratedValueDeserializer extends ValueDeserializer<GameOption.Enumerated.Value> {

    /// The known values of each value type, by their names
    private static final ClassValue<Map<String, GameOption.Enumerated.Value>> KNOWN_VALUES = new ClassValue<>() {
        @Override
        protected Map<String, GameOption.Enumerated.Value> computeValue(Class<?> valueType) {
            Map<String, GameOption.Enumerated.Value> knownValues = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            Class<?>[] permittedSubclasses = Objects.requireNonNullElse(valueType.getPermittedSubclasses(),
                                                                        new Class<?>[0]);
            Arrays.stream(permittedSubclasses)
                  .filter(Class::isEnum)
                  .flatMap(enumType -> Arrays.stream(Objects.requireNonNull(enumType.getEnumConstants())))
                  .forEach(constant -> names((Enum<?>) constant).forEach(
                          name -> knownValues.put(name, (GameOption.Enumerated.Value) constant)));
            return Collections.unmodifiableMap(knownValues);
        }
    };

    private final Map<String, GameOption.Enumerated.Value> knownValues;

    @SuppressWarnings("unused")
    public EnumeratedValueDeserializer() {
        this(Map.of());
    }

    private EnumeratedValueDeserializer(Map<String, GameOption.Enumerated.Value> knownValues) {
        this.knownValues = knownValues;
    }

    @Override
    public ValueDeserializer<?> createContextual(DeserializationContext ctxt, @Nullable BeanProperty property) {
        JavaType valueType = ctxt.getContextualType();
        if (valueType == null) {
            return ctxt.reportBadDefinition(GameOption.Enumerated.Value.class, "No value type to read");
        }
        return new EnumeratedValueDeserializer(KNOWN_VALUES.get(valueType.getRawClass()));
    }

    private static Stream<String> names(Enum<?> constant) {
        Field field;
        try {
            field = constant.getDeclaringClass().getField(constant.name());
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("Enum constants are public fields", e);
        }
        JsonProperty property = field.getAnnotation(JsonProperty.class);
        String name = property == null || property.value().isEmpty() ? constant.name() : property.value();
        JsonAlias aliases = field.getAnnotation(JsonAlias.class);
        return Stream.concat(Stream.of(name), aliases == null ? Stream.empty() : Arrays.stream(aliases.value()));
    }

    @Override
    public GameOption.Enumerated.Value deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
        if (!p.currentToken().isScalarValue()) {
            return ctxt.reportInputMismatch(this, "Expected a string or an int, got %s", p.currentToken());
        }
        String value = p.getString();
        GameOption.Enumerated.Value knownValue = knownValues.get(value);
        return knownValue == null ? new GameOption.Unknown(value) : knownValue;
    }
}
