package com.faforever.server.message.service;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/// An update of one player's achievement, consumed by the FAF API. The API reads camelCase, and the `operation`
/// property names the update.
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "operation")
@JsonSubTypes({
        @JsonSubTypes.Type(value = AchievementUpdate.Reveal.class, name = "REVEAL"),
        @JsonSubTypes.Type(value = AchievementUpdate.Unlock.class, name = "UNLOCK"),
        @JsonSubTypes.Type(value = AchievementUpdate.Increment.class, name = "INCREMENT"),
        @JsonSubTypes.Type(value = AchievementUpdate.SetStepsAtLeast.class, name = "SET_STEPS_AT_LEAST"),
})
@JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
public sealed interface AchievementUpdate {

    int playerId();

    Achievement achievementId();

    record Reveal(
            int playerId,
            Achievement achievementId
    ) implements AchievementUpdate {}

    record Unlock(
            int playerId,
            Achievement achievementId
    ) implements AchievementUpdate {}

    record Increment(
            int playerId,
            Achievement achievementId,
            int steps
    ) implements AchievementUpdate {}

    record SetStepsAtLeast(
            int playerId,
            Achievement achievementId,
            int steps
    ) implements AchievementUpdate {}
}
