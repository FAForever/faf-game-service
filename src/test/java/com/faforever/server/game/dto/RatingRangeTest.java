package com.faforever.server.game.dto;

import com.faforever.server.game.dto.setting.RatingRange;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

class RatingRangeTest {

    /**
     * @param enforce  whether the range is enforced
     * @param min      the minimum rating, or null for no minimum
     * @param max      the maximum rating, or null for no maximum
     * @param expected whether the range should be enforced
     */
    record ShouldEnforceCase(
            boolean enforce,
            @Nullable
            Integer min,
            @Nullable
            Integer max,
            boolean expected
    ) {}

    static final List<ShouldEnforceCase> SHOULD_ENFORCE = List.of(
            new ShouldEnforceCase(false, null, null, false),
            new ShouldEnforceCase(false, 1000, null, false),
            new ShouldEnforceCase(false, null, 2000, false),
            new ShouldEnforceCase(false, 1000, 2000, false),
            new ShouldEnforceCase(true, null, null, false),
            new ShouldEnforceCase(true, 1000, null, true),
            new ShouldEnforceCase(true, null, 2000, true),
            new ShouldEnforceCase(true, 1000, 2000, true));

    @ParameterizedTest
    @FieldSource("SHOULD_ENFORCE")
    void shouldEnforceRequiresEnforceAndBound(ShouldEnforceCase shouldEnforceCase) {
        RatingRange ratingRange = new RatingRange(shouldEnforceCase.enforce(), shouldEnforceCase.min(),
                                                  shouldEnforceCase.max());

        assertThat(ratingRange.shouldEnforce(), is(shouldEnforceCase.expected()));
    }

    /**
     * @param description shown as the test name
     * @param ratingRange the range the rating is checked against
     * @param rating      the rating to check
     * @param expected    whether the rating is in range
     */
    record InRangeCase(
            String description,
            RatingRange ratingRange,
            double rating,
            boolean expected
    ) {
        @Override
        public String toString() {
            return description;
        }
    }

    static final List<InRangeCase> IN_RANGE = List.of(
            new InRangeCase("Unenforced range accepts rating below min", new RatingRange(false, 1000, 2000), 500,
                            true),
            new InRangeCase("Unenforced range accepts rating above max", new RatingRange(false, 1000, 2000), 2500,
                            true),
            new InRangeCase("Enforced range without bounds accepts any rating", new RatingRange(true, null, null),
                            -500, true),
            new InRangeCase("Enforced range rejects rating below min", new RatingRange(true, 1000, 2000), 999.9,
                            false),
            new InRangeCase("Enforced range accepts rating at min", new RatingRange(true, 1000, 2000), 1000, true),
            new InRangeCase("Enforced range accepts rating within bounds", new RatingRange(true, 1000, 2000), 1500,
                            true),
            new InRangeCase("Enforced range accepts rating at max", new RatingRange(true, 1000, 2000), 2000, true),
            new InRangeCase("Enforced range rejects rating above max", new RatingRange(true, 1000, 2000), 2000.1,
                            false),
            new InRangeCase("Enforced min only accepts high rating", new RatingRange(true, 1000, null), 3000, true),
            new InRangeCase("Enforced min only rejects low rating", new RatingRange(true, 1000, null), 500, false),
            new InRangeCase("Enforced max only accepts low rating", new RatingRange(true, null, 2000), -500, true),
            new InRangeCase("Enforced max only rejects high rating", new RatingRange(true, null, 2000), 2500,
                            false));

    @ParameterizedTest
    @FieldSource("IN_RANGE")
    void inRangeChecksBoundsOnlyWhenEnforced(InRangeCase inRangeCase) {
        assertThat(inRangeCase.ratingRange().inRange(inRangeCase.rating()), is(inRangeCase.expected()));
    }
}
