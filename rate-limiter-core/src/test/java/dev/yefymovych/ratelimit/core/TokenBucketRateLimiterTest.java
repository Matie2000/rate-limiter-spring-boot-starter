package dev.yefymovych.ratelimit.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TokenBucketRateLimiterTest {

    private static final Duration IDLE = Duration.ofMinutes(10);

    private FakeTicker ticker;
    private TokenBucketRateLimiter limiter; // capacity 5, refill 1 token per second

    @BeforeEach
    void setUp() {
        ticker = new FakeTicker();
        limiter = new TokenBucketRateLimiter(5, 1.0, IDLE, ticker);
    }

    @Test
    void aFreshBucketAllowsABurstUpToCapacityThenRejects() {
        Decision first = limiter.tryAcquire("client");
        assertThat(first.limit()).isEqualTo(5);
        assertThat(first.remaining()).isEqualTo(4);

        assertThat(drain(4)).isEqualTo(4);

        Decision rejected = limiter.tryAcquire("client");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remaining()).isZero();
    }

    @Test
    void retryAfterIsTheTimeUntilTheNextTokenIsEarned() {
        drain(5);
        assertThat(limiter.tryAcquire("client").retryAfter()).isEqualTo(Duration.ofSeconds(1));

        ticker.advance(Duration.ofMillis(400));

        assertThat(limiter.tryAcquire("client").retryAfter()).isEqualTo(Duration.ofMillis(600));
    }

    @Test
    void oneTokenReturnsAfterOneRefillIntervalAndNotBefore() {
        drain(5);

        ticker.advance(Duration.ofMillis(999));
        assertThat(limiter.tryAcquire("client").allowed()).isFalse();

        ticker.advance(Duration.ofMillis(1));
        assertThat(limiter.tryAcquire("client").allowed()).isTrue();
        assertThat(limiter.tryAcquire("client").allowed()).isFalse();
    }

    @Test
    void refillNeverExceedsCapacity() {
        drain(5);
        ticker.advance(Duration.ofHours(1));

        assertThat(drain(20)).isEqualTo(5);
    }

    @Test
    void fractionalTokensAccumulateAcrossRequests() {
        TokenBucketRateLimiter slow = new TokenBucketRateLimiter(2, 0.5, IDLE, ticker); // 1 token per 2 s
        slow.tryAcquire("client");
        slow.tryAcquire("client");

        ticker.advance(Duration.ofSeconds(1)); // half a token: not enough
        Decision half = slow.tryAcquire("client");
        assertThat(half.allowed()).isFalse();
        assertThat(half.retryAfter()).isEqualTo(Duration.ofSeconds(1));

        ticker.advance(Duration.ofSeconds(1)); // the other half arrives
        assertThat(slow.tryAcquire("client").allowed()).isTrue();
    }

    @Test
    void refillFasterThanOnePerSecondWorks() {
        TokenBucketRateLimiter fast = new TokenBucketRateLimiter(10, 4.0, IDLE, ticker); // 1 token per 250 ms
        for (int i = 0; i < 10; i++) {
            fast.tryAcquire("client");
        }

        ticker.advance(Duration.ofMillis(750));

        for (int i = 0; i < 3; i++) {
            assertThat(fast.tryAcquire("client").allowed()).isTrue();
        }
        assertThat(fast.tryAcquire("client").allowed()).isFalse();
    }

    @Test
    void longRunAllowsTheBurstPlusTheRefillRate() {
        int allowed = 0;
        for (int second = 0; second < 60; second++) {
            for (int attempt = 0; attempt < 3; attempt++) { // the client tries 3 times per second
                if (limiter.tryAcquire("client").allowed()) {
                    allowed++;
                }
            }
            ticker.advance(Duration.ofSeconds(1));
        }

        assertThat(allowed).isEqualTo(5 + 59); // the burst, plus one token per second seen after the first second
    }

    @Test
    void keysHaveSeparateBuckets() {
        drain(5);

        assertThat(limiter.tryAcquire("client").allowed()).isFalse();
        assertThat(limiter.tryAcquire("other").allowed()).isTrue();
    }

    @Test
    void invalidArgumentsAreRejected() {
        assertThatThrownBy(() -> new TokenBucketRateLimiter(0, 1.0, IDLE, ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("capacity must be at least 1");
        for (double badRate : new double[] {0.0, -0.5, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThatThrownBy(() -> new TokenBucketRateLimiter(5, badRate, IDLE, ticker))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("refillPerSecond");
        }
        // An empty bucket needs 5 s to fill up; forgetting it after 4 s would hand out free tokens.
        assertThatThrownBy(() -> new TokenBucketRateLimiter(5, 1.0, Duration.ofSeconds(4), ticker))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("idleTimeout");
        assertThatThrownBy(() -> limiter.tryAcquire(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void idleBucketsAreEvictedAndComeBackFull() {
        drain(5);
        limiter.tryAcquire("idle-2");
        assertThat(limiter.trackedKeyCount()).isEqualTo(2);

        ticker.advance(IDLE.plusSeconds(1));
        limiter.tryAcquire("fresh");

        assertThat(limiter.trackedKeyCount()).isEqualTo(1);
        assertThat(limiter.tryAcquire("client").remaining()).isEqualTo(4);
    }

    @Test
    void convenienceConstructorUsesTheSystemClock() {
        assertThat(new TokenBucketRateLimiter(5, 1.0).tryAcquire("k").allowed()).isTrue();
    }

    private int drain(int attempts) {
        int allowed = 0;
        for (int i = 0; i < attempts; i++) {
            if (limiter.tryAcquire("client").allowed()) {
                allowed++;
            }
        }
        return allowed;
    }
}
