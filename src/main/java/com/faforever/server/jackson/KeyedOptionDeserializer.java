package com.faforever.server.jackson;

import com.faforever.server.message.client.dto.OptionValue;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/// Reads an option sent as `[key, value]`, choosing its type with the `optionType`'s [KeyNames].
///
/// A listed record is read from the keys listed for it, case-insensitively, with its single component read from the
/// value. Every other key is read as the [KeyNames#other()] record, with the key as sent and the [OptionValue].
public abstract class KeyedOptionDeserializer<T> extends ValueDeserializer<T> {

    private final Class<?> optionType;
    private final Map<String, Constructor<?>> knownOptions;
    private final Constructor<?> otherOption;

    protected KeyedOptionDeserializer(Class<?> optionType) {
        this.optionType = optionType;
        KeyNames keyNames = optionType.getAnnotation(KeyNames.class);
        if (keyNames == null) {
            throw new IllegalArgumentException(optionType + " has no KeyNames");
        }
        Map<String, Constructor<?>> knownOptions = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (KeyNames.Key key : keyNames.value()) {
            Constructor<?> constructor = canonicalConstructor(optionType, key.value());
            if (constructor.getParameterCount() != 1) {
                throw new IllegalArgumentException(key.value() + " must have a single component");
            }
            Stream.concat(Stream.of(key.name()).filter(name -> !name.isEmpty()), Arrays.stream(key.names()))
                  .forEach(name -> {
                      if (knownOptions.put(name, constructor) != null) {
                          throw new IllegalArgumentException("Duplicate key " + name + " in " + optionType);
                      }
                  });
        }
        this.knownOptions = Collections.unmodifiableMap(knownOptions);
        this.otherOption = canonicalConstructor(optionType, keyNames.other());
        checkParameters(otherOption);
    }

    private static Constructor<?> canonicalConstructor(Class<?> optionType, Class<?> record) {
        if (!record.isRecord() || !optionType.isAssignableFrom(record)) {
            throw new IllegalArgumentException(record + " is not a record implementing " + optionType);
        }
        Class<?>[] componentTypes = Arrays.stream(record.getRecordComponents())
                                          .map(RecordComponent::getType)
                                          .toArray(Class<?>[]::new);
        try {
            return record.getDeclaredConstructor(componentTypes);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("Records always have a canonical constructor", e);
        }
    }

    private static void checkParameters(Constructor<?> constructor) {
        if (!Arrays.equals(constructor.getParameterTypes(), new Class<?>[]{String.class, OptionValue.class})) {
            throw new IllegalArgumentException(
                    constructor.getDeclaringClass() + " must have the components " + Arrays.toString(
                            new Class<?>[]{String.class, OptionValue.class}));
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public T deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
        JsonNode node = ctxt.readTree(p);
        if (!node.isArray() || node.size() != 2 || !node.get(0).isString()) {
            return ctxt.reportInputMismatch(this, "Expected [key, value] for %s, got %s", optionType.getSimpleName(),
                                            node);
        }
        String key = node.get(0).stringValue();
        JsonNode valueNode = node.get(1);
        // Checked here because Jackson would coerce other values to a known option's component type, such as a
        // boolean to a String or a float to an Integer
        if (!valueNode.isString() && !valueNode.isInt()) {
            return ctxt.reportInputMismatch(this, "Expected a string or an int value for %s %s, got %s",
                                            optionType.getSimpleName(), key, valueNode);
        }
        Constructor<?> knownOption = knownOptions.get(key);
        Constructor<?> constructor = knownOption == null ? otherOption : knownOption;
        Object[] args = knownOption == null ?
                        new Object[]{key, ctxt.readTreeAsValue(valueNode, OptionValue.class)} :
                        new Object[]{ctxt.readTreeAsValue(valueNode, knownOption.getParameterTypes()[0])};
        try {
            return (T) constructor.newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw ctxt.instantiationException(constructor.getDeclaringClass(), e);
        }
    }
}
