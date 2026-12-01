package dev.yefymovych.ratelimit.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FixedWindowRateLimiterTest {

    private static final Duration WINDOW = Duration.ofSeconds(10);

    private FakeTicker ticker;
    private FixedWindowRateLimiter limiter; // 3 requests per 10 s, idle timeout 20 s

    @BeforeEach
    void setUp() {
        ticker = new FakeTicker();
        limiter = new FixedWindowRateLimiter(3, WINDOW, WINDOW.multipliedBy(2), ticker);
    }

    @Test
    void allowsExactlyLimitRequestsThenRejects() {
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire("client").allowed()).as("request %d", i + 1).isTrue();
        }

        assertThat(limiter.tryAcquire("client").allowed()).isFalse();
        assertThat(limiter.tryAcquire("client").allowed()).isFalse();
    }

    @Test
    void remainingCountsDownToZero() {
        Decision first = limiter.tryAcquire("client");

        assertThat(first.limit()).isEqualTo(3);
        assertThat(first.remaining()).isEqualTo(2);
        assertThat(first.retryAfter()).isEqualTo(Duration.ZERO);
        assertThat(limiter.tryAcquire("client").remaining()).isEqualTo(1);
        assertThat(limiter.tryAcquire("client").remaining()).isZero();
    }

    @Test
    void rejectedDecisionTellsTimeUntilTheWindowEnds() {
        exhaust("client");
        ticker.advance(Duration.ofSeconds(4));

        Decision rejected = limiter.tryAcquire("client");

        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remaining()).isZero();
        assertThat(rejected.retryAfter()).isEqualTo(Duration.ofSeconds(6));
    }

    @Test
    void requestIsAllowedAgainExactlyWhenRetryAfterHasPassed() {
        exhaust("client");
        Duration wait = limiter.tryAcquire("client").retryAfter();

        ticker.advance(wait.minusNanos(1));
        assertThat(limiter.tryAcquire("client").allowed()).as("one nanosecond too early").isFalse();

        ticker.advance(Duration.ofNanos(1));
        assertThat(limiter.tryAcquire("client").allowed()).as("exactly at the boundary").isTrue();
    }

    @Test
    void newWindowStartsWithAFullQuotaEvenAfterManyRejections() {
        exhaust("client");
        for (int i = 0; i < 50; i++) {
            limiter.tryAcquire("client"); // rejected; must not eat into the next window
        }
        ticker.advance(WINDOW);

        assertThat(limiter.tryAcquire("client").remaining()).isEqualTo(2);
    }

    @Test
    void keysAreLimitedIndependently() {
        exhaust("alice");

        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
        assertThat(limiter.tryAcquire("bob").allowed()).isTrue();
    }

    @Test
    void windowsAreAlignedToTheMomentTheLimiterWasCreated() {
        // Also covers a clock that starts at a negative value, which System.nanoTime() may do.
        FakeTicker lateTicker = new FakeTicker(-7_000_000_000L);
        FixedWindowRateLimiter late = new FixedWindowRateLimiter(1, WINDOW, WINDOW, lateTicker);

        assertThat(late.tryAcquire("k").allowed()).isTrue();
        lateTicker.advance(Duration.ofSeconds(9));
        assertThat(late.tryAcquire("k").allowed()).isFalse();
        lateTicker.advance(Duration.ofSeconds(1));
        assertThat(late.tryAcquire("k").allowed()).isTrue();
    }

    @Test
    void invalidLimitAndWindowAreRejected() {
        assertThatThrownBy(() -> new FixedWindowRateLimiter(0, WINDOW, WINDOW, ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("limit must be at least 1");
        assertThatThrownBy(() -> new FixedWindowRateLimiter(-5, WINDOW, WINDOW, ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("limit must be at least 1");
        assertThatThrownBy(() -> new FixedWindowRateLimiter(1, Duration.ZERO, WINDOW, ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("window must be positive");
        assertThatThrownBy(() -> new FixedWindowRateLimiter(1, Duration.ofSeconds(-1), WINDOW, ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("window must be positive");
        assertThatThrownBy(() -> new FixedWindowRateLimiter(1, Duration.ofDays(365L * 1000), WINDOW, ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("too large");
    }

    @Test
    void idleTimeoutShorterThanTheWindowIsRejected() {
        assertThatThrownBy(() -> new FixedWindowRateLimiter(1, WINDOW, Duration.ofSeconds(9), ticker))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idleTimeout");
    }

    @Test
    void nullArgumentsAreRejected() {
        assertThatThrownBy(() -> new FixedWindowRateLimiter(1, null, WINDOW, ticker))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FixedWindowRateLimiter(1, WINDOW, WINDOW, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> limiter.tryAcquire(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void idleKeysAreEvictedButActiveKeysSurvive() {
        limiter.tryAcquire("idle");
        limiter.tryAcquire("active");
        ticker.advance(Duration.ofSeconds(15));
        limiter.tryAcquire("active"); // refreshed at t = 15 s
        assertThat(limiter.trackedKeyCount()).isEqualTo(2);

        ticker.advance(Duration.ofSeconds(10)); // t = 25 s: "idle" unused for 25 s (> 20 s), "active" for 10 s
        limiter.tryAcquire("fresh");

        assertThat(limiter.trackedKeyCount()).isEqualTo(2); // "active" and "fresh"
    }

    @Test
    void memoryStaysBoundedWhenEveryRequestUsesANewKey() {
        for (int round = 0; round < 100; round++) {
            for (int i = 0; i < 100; i++) {
                limiter.tryAcquire("key-" + round + "-" + i);
            }
            ticker.advance(Duration.ofSeconds(21));
        }

        // 10,000 distinct keys were seen, but only the most recent rounds can still be present.
        assertThat(limiter.trackedKeyCount()).isLessThanOrEqualTo(200);
    }

    private void exhaust(String key) {
        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire(key);
        }
    }
}
