package com.faforever.server.jackson;

import com.faforever.server.message.client.dto.OptionValue;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiFunction;
import java.util.function.Function;

/// Reads an option sent as `[key, value]`. The key picks the option's type case-insensitively, keeping the key as
/// sent for the options without a dedicated type.
public abstract class KeyedOptionDeserializer<T> extends ValueDeserializer<T> {

    private final Class<?> optionType;
    private final Map<String, Function<OptionValue, ? extends T>> knownOptions;
    private final BiFunction<String, OptionValue, ? extends T> otherOption;

    protected KeyedOptionDeserializer(Class<?> optionType, Map<String, Function<OptionValue, ? extends T>> knownOptions,
                                      BiFunction<String, OptionValue, ? extends T> otherOption) {
        this.optionType = optionType;
        TreeMap<String, Function<OptionValue, ? extends T>> caseInsensitiveOptions =
                new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitiveOptions.putAll(knownOptions);
        this.knownOptions = Collections.unmodifiableMap(caseInsensitiveOptions);
        this.otherOption = otherOption;
    }

    @Override
    public T deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
        JsonNode node = ctxt.readTree(p);
        if (!node.isArray() || node.size() != 2 || !node.get(0).isString()) {
            return ctxt.reportInputMismatch(this, "Expected [key, value] for %s, got %s", optionType.getSimpleName(),
                                            node);
        }
        String key = node.get(0).stringValue();
        OptionValue value = ctxt.readTreeAsValue(node.get(1), OptionValue.class);
        Function<OptionValue, ? extends T> knownOption = knownOptions.get(key);
        if (knownOption == null) {
            return otherOption.apply(key, value);
        }
        try {
            return knownOption.apply(value);
        } catch (NumberFormatException e) {
            return ctxt.reportInputMismatch(this, "Invalid value %s for %s %s", value, optionType.getSimpleName(),
                                            key);
        }
    }
}
