package com.faforever.server.message.service;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/// Adds `count` to one player's event counter, consumed by the FAF API. The API reads camelCase.
@JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
public record EventUpdate(
        int playerId,
        String eventId,
        int count
) {}
