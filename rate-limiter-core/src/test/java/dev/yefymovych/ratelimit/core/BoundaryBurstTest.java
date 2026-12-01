package dev.yefymovych.ratelimit.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * The classic weakness of the fixed window, shown side by side with the sliding window:
 * the client waits until the end of a window, spends its whole quota, and spends it again
 * right after the boundary.
 */
class BoundaryBurstTest {

    private static final int LIMIT = 10;
    private static final Duration WINDOW = Duration.ofSeconds(10);

    @Test
    void fixedWindowLetsTwiceTheLimitThroughAroundTheBoundary() {
        FakeTicker ticker = new FakeTicker();
        RateLimiter limiter = new FixedWindowRateLimiter(LIMIT, WINDOW, WINDOW, ticker);

        ticker.advance(Duration.ofMillis(9_900)); // last 100 ms of window 0
        int beforeBoundary = countAllowed(limiter, 2 * LIMIT);
        ticker.advance(Duration.ofMillis(200)); // first 100 ms of window 1
        int afterBoundary = countAllowed(limiter, 2 * LIMIT);

        assertThat(beforeBoundary).isEqualTo(LIMIT);
        assertThat(afterBoundary).isEqualTo(LIMIT);
        assertThat(beforeBoundary + afterBoundary).isEqualTo(2 * LIMIT); // 20 requests in 200 ms
    }

    @Test
    void slidingWindowDoesNotLetTheBurstThrough() {
        FakeTicker ticker = new FakeTicker();
        RateLimiter limiter = new SlidingWindowRateLimiter(LIMIT, WINDOW, WINDOW.multipliedBy(2), ticker);

        ticker.advance(Duration.ofMillis(9_900));
        int beforeBoundary = countAllowed(limiter, 2 * LIMIT);
        ticker.advance(Duration.ofMillis(200));
        int afterBoundary = countAllowed(limiter, 2 * LIMIT);

        assertThat(beforeBoundary).isEqualTo(LIMIT);
        // The previous window still weighs 99%, so only the sliver of quota that has faded fits.
        assertThat(afterBoundary).isLessThanOrEqualTo(1);
        assertThat(beforeBoundary + afterBoundary).isLessThanOrEqualTo(LIMIT + 1);
    }

    @Test
    void tokenBucketBoundsTheBurstByItsCapacity() {
        FakeTicker ticker = new FakeTicker();
        RateLimiter limiter = new TokenBucketRateLimiter(LIMIT, 1.0, Duration.ofMinutes(1), ticker);

        ticker.advance(Duration.ofMillis(9_900));
        int first = countAllowed(limiter, 2 * LIMIT);
        ticker.advance(Duration.ofMillis(200)); // only 0.2 tokens earned in between
        int second = countAllowed(limiter, 2 * LIMIT);

        assertThat(first).isEqualTo(LIMIT);
        assertThat(second).isZero();
    }

    private static int countAllowed(RateLimiter limiter, int attempts) {
        int allowed = 0;
        for (int i = 0; i < attempts; i++) {
            if (limiter.tryAcquire("client").allowed()) {
                allowed++;
            }
        }
        return allowed;
    }
}
