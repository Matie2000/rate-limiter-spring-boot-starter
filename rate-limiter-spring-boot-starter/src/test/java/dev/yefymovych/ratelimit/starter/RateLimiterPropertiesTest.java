package dev.yefymovych.ratelimit.starter;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.yefymovych.ratelimit.starter.RateLimiterProperties.LimiterProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RateLimiterPropertiesTest {

    private final RateLimiterProperties properties = new RateLimiterProperties();

    @Test
    void validConfigurationsPass() {
        properties.getLimiters().put("a", windowLimiter(Algorithm.FIXED_WINDOW, 5, Duration.ofSeconds(10)));
        properties.getLimiters().put("b", windowLimiter(Algorithm.SLIDING_WINDOW, 5, Duration.ofSeconds(10)));
        properties.getLimiters().put("c", tokenBucket(5, 1.0));

        assertThatCode(properties::validate).doesNotThrowAnyException();
        assertThatCode(new RateLimiterProperties()::validate).as("no limiters at all").doesNotThrowAnyException();
    }

    @Test
    void everyProblemIsReportedAtOnce() {
        properties.getLimiters().put("no-algorithm", new LimiterProperties());
        properties.getLimiters().put("bad-window", windowLimiter(Algorithm.FIXED_WINDOW, 0, Duration.ZERO));

        assertThatThrownBy(properties::validate)
                .isInstanceOf(InvalidRateLimitConfigurationException.class)
                .hasMessageContaining("ratelimit.limiters.no-algorithm.algorithm is required")
                .hasMessageContaining("fixed-window, sliding-window, token-bucket")
                .hasMessageContaining("ratelimit.limiters.bad-window.limit must be at least 1 but was 0")
                .hasMessageContaining("ratelimit.limiters.bad-window.window must be positive");
    }

    @Test
    void tokenBucketNeedsCapacityAndARefillRate() {
        LimiterProperties empty = new LimiterProperties();
        empty.setAlgorithm(Algorithm.TOKEN_BUCKET);
        properties.getLimiters().put("tb", empty);

        assertThatThrownBy(properties::validate)
                .hasMessageContaining("ratelimit.limiters.tb.capacity is required")
                .hasMessageContaining("ratelimit.limiters.tb.refill-per-second is required");
    }

    @Test
    void refillRateMustBePositive() {
        properties.getLimiters().put("tb", tokenBucket(5, -1.0));

        assertThatThrownBy(properties::validate)
                .hasMessageContaining("ratelimit.limiters.tb.refill-per-second must be a positive number");
    }

    @Test
    void settingsThatTheAlgorithmIgnoresAreReported() {
        LimiterProperties mixed = windowLimiter(Algorithm.FIXED_WINDOW, 5, Duration.ofSeconds(10));
        mixed.setRefillPerSecond(2.0);
        properties.getLimiters().put("mixed", mixed);

        assertThatThrownBy(properties::validate)
                .hasMessageContaining("ratelimit.limiters.mixed.refill-per-second is not used by fixed-window");
    }

    private static LimiterProperties windowLimiter(Algorithm algorithm, int limit, Duration window) {
        LimiterProperties limiter = new LimiterProperties();
        limiter.setAlgorithm(algorithm);
        limiter.setLimit(limit);
        limiter.setWindow(window);
        return limiter;
    }

    private static LimiterProperties tokenBucket(int capacity, double refillPerSecond) {
        LimiterProperties limiter = new LimiterProperties();
        limiter.setAlgorithm(Algorithm.TOKEN_BUCKET);
        limiter.setCapacity(capacity);
        limiter.setRefillPerSecond(refillPerSecond);
        return limiter;
    }
}
