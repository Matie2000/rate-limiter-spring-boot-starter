package dev.yefymovych.ratelimit.core;

import java.time.Duration;
import java.util.Objects;

/**
 * The outcome of {@link RateLimiter#tryAcquire(String)}.
 *
 * @param allowed    whether the request may proceed
 * @param limit      the maximum number of requests the limiter allows (the bucket capacity for a
 *                   token bucket)
 * @param remaining  how many more requests would be allowed right now; always 0 when rejected
 * @param retryAfter how long until a request would be allowed again; {@link Duration#ZERO} when
 *                   the request was allowed
 */
public record Decision(boolean allowed, int limit, int remaining, Duration retryAfter) {

    public Decision {
        Objects.requireNonNull(retryAfter, "retryAfter must not be null");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1 but was " + limit);
        }
        if (remaining < 0 || remaining > limit) {
            throw new IllegalArgumentException(
                    "remaining must be between 0 and limit (" + limit + ") but was " + remaining);
        }
        if (retryAfter.isNegative()) {
            throw new IllegalArgumentException("retryAfter must not be negative but was " + retryAfter);
        }
        if (allowed && !retryAfter.isZero()) {
            throw new IllegalArgumentException("an allowed decision must have a zero retryAfter");
        }
        if (!allowed && remaining != 0) {
            throw new IllegalArgumentException("a rejected decision must have zero remaining");
        }
    }

    /** Creates the decision for a request that may proceed. */
    public static Decision permit(int limit, int remaining) {
        return new Decision(true, limit, remaining, Duration.ZERO);
    }

    /** Creates the decision for a request that must be turned away. */
    public static Decision reject(int limit, Duration retryAfter) {
        return new Decision(false, limit, 0, retryAfter);
    }
}
