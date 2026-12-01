package dev.yefymovych.ratelimit.core;

import java.time.Duration;
import java.util.Objects;

/** Argument checks shared by the limiters, so every constructor reports mistakes the same way. */
final class Preconditions {

    private Preconditions() {
    }

    static int requireAtLeastOne(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be at least 1 but was " + value);
        }
        return value;
    }

    static double requirePositive(double value, String name) {
        // The negated comparison also rejects NaN, which "value <= 0" would let through.
        if (!(value > 0) || Double.isInfinite(value)) {
            throw new IllegalArgumentException(name + " must be a positive, finite number but was " + value);
        }
        return value;
    }

    /** Checks that a duration is positive and converts it to nanoseconds. */
    static long requirePositiveNanos(Duration duration, String name) {
        Objects.requireNonNull(duration, name + " must not be null");
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive but was " + duration);
        }
        try {
            return duration.toNanos();
        } catch (ArithmeticException tooLarge) {
            throw new IllegalArgumentException(name + " is too large to be measured in nanoseconds: " + duration);
        }
    }

    static void requireAtLeast(long actualNanos, long minimumNanos, String name, String reason) {
        if (actualNanos < minimumNanos) {
            throw new IllegalArgumentException(name + " must be at least " + Duration.ofNanos(minimumNanos)
                    + " (" + reason + ") but was " + Duration.ofNanos(actualNanos));
        }
    }
}
