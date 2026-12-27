package com.faforever.server.jackson;

import com.faforever.server.message.client.dto.KeyedOption;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/// Writes an option as the `[key, value]` pair it is read from, so [KeyedOptionDeserializer] reads it back.
public class KeyedOptionSerializer extends ValueSerializer<KeyedOption<?>> {

    @Override
    public void serialize(KeyedOption<?> option, JsonGenerator gen, SerializationContext ctxt)
            throws JacksonException {
        gen.writeStartArray();
        gen.writeString(option.key());
        ctxt.writeValue(gen, option.value());
        gen.writeEndArray();
    }
}
