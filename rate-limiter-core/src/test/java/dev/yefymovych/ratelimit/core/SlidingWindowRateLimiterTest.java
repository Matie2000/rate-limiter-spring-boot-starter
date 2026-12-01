package dev.yefymovych.ratelimit.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SlidingWindowRateLimiterTest {

    private static final Duration WINDOW = Duration.ofSeconds(10);
    private static final Duration TOLERANCE = Duration.ofMillis(1);

    private FakeTicker ticker;
    private SlidingWindowRateLimiter limiter; // limit 10 per 10 s

    @BeforeEach
    void setUp() {
        ticker = new FakeTicker();
        limiter = new SlidingWindowRateLimiter(10, WINDOW, WINDOW.multipliedBy(2), ticker);
    }

    @Test
    void allowsExactlyLimitRequestsThenRejects() {
        assertThat(acquireTimes(limiter, "client", 10)).isEqualTo(10);

        Decision rejected = limiter.tryAcquire("client");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.limit()).isEqualTo(10);
        assertThat(rejected.remaining()).isZero();
    }

    @Test
    void remainingCountsDownToZero() {
        assertThat(limiter.tryAcquire("client").remaining()).isEqualTo(9);
        assertThat(limiter.tryAcquire("client").remaining()).isEqualTo(8);
    }

    @Test
    void previousWindowCountsWithAFadingWeight() {
        acquireTimes(limiter, "client", 10);

        ticker.advance(Duration.ofSeconds(10)); // exactly at the boundary: the old 10 still weigh 10
        assertThat(limiter.tryAcquire("client").allowed()).isFalse();

        ticker.advance(Duration.ofSeconds(5)); // 50% into window 1: the old 10 weigh 5
        assertThat(acquireTimes(limiter, "client", 10)).isEqualTo(5);
    }

    @Test
    void afterTwoQuietWindowsTheQuotaIsFullAgain() {
        acquireTimes(limiter, "client", 10);
        ticker.advance(Duration.ofSeconds(20));

        assertThat(acquireTimes(limiter, "client", 10)).isEqualTo(10);
    }

    @Test
    void rejectedRequestsDoNotCountTowardsTheWindow() {
        acquireTimes(limiter, "client", 10);
        acquireTimes(limiter, "client", 100); // all rejected
        ticker.advance(Duration.ofSeconds(15));

        assertThat(acquireTimes(limiter, "client", 10)).isEqualTo(5);
    }

    @Test
    void retryAfterWhenTheOldWindowIsTheOnlyObstacle() {
        acquireTimes(limiter, "client", 10);
        ticker.advance(Duration.ofSeconds(15));
        assertThat(acquireTimes(limiter, "client", 10)).isEqualTo(5);

        Decision rejected = limiter.tryAcquire("client");

        // previous = 10, current = 5: one more request fits once the old weight drops to 0.4,
        // which is at 6 s into the window, i.e. 1 s from now.
        assertThat(rejected.retryAfter()).isBetween(Duration.ofSeconds(1), Duration.ofSeconds(1).plus(TOLERANCE));
        ticker.advance(rejected.retryAfter());
        assertThat(limiter.tryAcquire("client").allowed()).isTrue();
    }

    @Test
    void retryAfterWhenTheCurrentWindowIsCompletelyUsedUp() {
        SlidingWindowRateLimiter small = new SlidingWindowRateLimiter(4, WINDOW, WINDOW.multipliedBy(2), ticker);
        acquireTimes(small, "client", 4);

        Decision rejected = small.tryAcquire("client");

        // 10 s until the next window, then the 4 old requests must fade to weight 0.75 (2.5 s).
        assertThat(rejected.retryAfter())
                .isBetween(Duration.ofMillis(12_500), Duration.ofMillis(12_500).plus(TOLERANCE));
        ticker.advance(rejected.retryAfter().minus(TOLERANCE));
        assertThat(small.tryAcquire("client").allowed()).as("slightly too early").isFalse();
        ticker.advance(TOLERANCE.multipliedBy(2));
        assertThat(small.tryAcquire("client").allowed()).as("after the advertised wait").isTrue();
    }

    @Test
    void keysAreLimitedIndependently() {
        acquireTimes(limiter, "alice", 10);

        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
        assertThat(limiter.tryAcquire("bob").allowed()).isTrue();
    }

    @Test
    void invalidArgumentsAreRejected() {
        assertThatThrownBy(() -> new SlidingWindowRateLimiter(0, WINDOW, WINDOW.multipliedBy(2), ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("limit must be at least 1");
        assertThatThrownBy(() -> new SlidingWindowRateLimiter(1, Duration.ZERO, WINDOW, ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("window must be positive");
        assertThatThrownBy(() -> new SlidingWindowRateLimiter(1, WINDOW, Duration.ofSeconds(19), ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("two windows");
    }

    @Test
    void idleKeysAreEvicted() {
        limiter.tryAcquire("idle-1");
        limiter.tryAcquire("idle-2");

        ticker.advance(Duration.ofSeconds(21));
        limiter.tryAcquire("fresh");

        assertThat(limiter.trackedKeyCount()).isEqualTo(1);
    }

    private static int acquireTimes(RateLimiter limiter, String key, int attempts) {
        int allowed = 0;
        for (int i = 0; i < attempts; i++) {
            if (limiter.tryAcquire(key).allowed()) {
                allowed++;
            }
        }
        return allowed;
    }
}
