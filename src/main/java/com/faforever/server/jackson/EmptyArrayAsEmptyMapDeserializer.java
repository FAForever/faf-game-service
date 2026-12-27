package com.faforever.server.jackson;

import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.BeanProperty;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.ValueDeserializer;

import java.util.Map;

/// Reads the annotated map property, also accepting `[]` as an empty map. Lua has no distinct empty object, so the
/// game's JSON encoder writes an empty table as an empty array.
public class EmptyArrayAsEmptyMapDeserializer extends ValueDeserializer<Map<?, ?>> {

    private final @Nullable JavaType type;

    @SuppressWarnings("unused")
    public EmptyArrayAsEmptyMapDeserializer() {
        this(null);
    }

    private EmptyArrayAsEmptyMapDeserializer(@Nullable JavaType type) {
        this.type = type;
    }

    @Override
    public ValueDeserializer<?> createContextual(DeserializationContext context, @Nullable BeanProperty property) {
        if (property == null) {
            return this;
        }
        return new EmptyArrayAsEmptyMapDeserializer(property.getType());
    }

    @Override
    public Map<?, ?> deserialize(JsonParser p, DeserializationContext context) throws JacksonException {
        if (type == null) {
            return context.reportBadDefinition(Map.class,
                                               "EmptyArrayAsEmptyMapDeserializer must be used on a property, to know its type");
        }
        if (p.hasToken(JsonToken.START_ARRAY)) {
            if (p.nextToken() != JsonToken.END_ARRAY) {
                return (Map<?, ?>) context.handleUnexpectedToken(type, p);
            }
            return Map.of();
        }
        return context.readValue(p, type);
    }
}
