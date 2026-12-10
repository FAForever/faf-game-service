package com.faforever.server.testutil;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

/**
 * An {@link InstantSource} whose time only moves when a test advances it.
 */
public class ManualInstantSource implements InstantSource {

    private Instant instant;

    public ManualInstantSource() {
        instant = Instant.EPOCH;
    }

    public ManualInstantSource(Instant start) {
        this.instant = start;
    }

    @Override
    public Instant instant() {
        return instant;
    }

    public void advance(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("Cannot move time backwards: " + duration);
        }
        instant = instant.plus(duration);
    }

    public void advanceTo(Instant target) {
        if (target.isBefore(instant)) {
            throw new IllegalArgumentException("Cannot move time backwards from " + instant + " to " + target);
        }
        instant = target;
    }
}
