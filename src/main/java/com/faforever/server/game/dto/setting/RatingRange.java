package com.faforever.server.game.dto.setting;

import org.jspecify.annotations.Nullable;

public record RatingRange(boolean enforce, @Nullable Integer min, @Nullable Integer max) {

    public boolean shouldEnforce() {
        return enforce() && (min() != null || max() != null);
    }

    public boolean inRange(double rating) {
        return !enforce() || ((min() == null || rating >= min()) && (max() == null || rating <= max()));
    }

}
