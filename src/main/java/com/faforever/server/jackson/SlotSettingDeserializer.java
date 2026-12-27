package com.faforever.server.jackson;

import com.faforever.server.message.client.GPGMessage;
import com.faforever.server.message.client.dto.SlotOption;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

/// Reads a slot setting sent as `[holder, key, value]`, the option being read by [SlotOptionDeserializer].
public abstract class SlotSettingDeserializer<T extends GPGMessage.Client.SlotSetting> extends ValueDeserializer<T> {

    @Override
    public T deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
        JsonNode node = ctxt.readTree(p);
        if (!node.isArray() || node.size() != 3) {
            return ctxt.reportInputMismatch(this, "Expected [holder, key, value], got %s", node);
        }
        JsonNode optionNode = ctxt.getNodeFactory().arrayNode().add(node.get(1)).add(node.get(2));
        return create(node.get(0), ctxt.readTreeAsValue(optionNode, SlotOption.class), ctxt);
    }

    protected abstract T create(JsonNode holder, SlotOption<?> option, DeserializationContext ctxt);

    public static class AIOption extends SlotSettingDeserializer<GPGMessage.AIOption> {
        @Override
        protected GPGMessage.AIOption create(JsonNode holder, SlotOption<?> option, DeserializationContext ctxt) {
            return new GPGMessage.AIOption(ctxt.readTreeAsValue(holder, String.class), option);
        }
    }

    public static class PlayerOption extends SlotSettingDeserializer<GPGMessage.PlayerOption> {
        @Override
        protected GPGMessage.PlayerOption create(JsonNode holder, SlotOption<?> option, DeserializationContext ctxt) {
            return new GPGMessage.PlayerOption(ctxt.readTreeAsValue(holder, int.class), option);
        }
    }
}
