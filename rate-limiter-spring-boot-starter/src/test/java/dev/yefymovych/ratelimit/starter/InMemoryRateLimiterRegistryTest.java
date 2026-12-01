package dev.yefymovych.ratelimit.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.yefymovych.ratelimit.core.FakeTicker;
import dev.yefymovych.ratelimit.core.RateLimiter;
import dev.yefymovych.ratelimit.starter.RateLimiterProperties.LimiterProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class InMemoryRateLimiterRegistryTest {

    private final FakeTicker ticker = new FakeTicker();

    @Test
    void buildsLimitersThatBehaveAccordingToTheirAlgorithm() {
        RateLimiterProperties properties = new RateLimiterProperties();
        properties.getLimiters().put("fixed", window(Algorithm.FIXED_WINDOW));
        properties.getLimiters().put("sliding", window(Algorithm.SLIDING_WINDOW));
        LimiterProperties bucket = new LimiterProperties();
        bucket.setAlgorithm(Algorithm.TOKEN_BUCKET);
        bucket.setCapacity(2);
        bucket.setRefillPerSecond(0.1);
        properties.getLimiters().put("bucket", bucket);

        InMemoryRateLimiterRegistry registry = InMemoryRateLimiterRegistry.fromProperties(properties, ticker);

        for (String name : new String[] {"fixed", "sliding", "bucket"}) {
            RateLimiter limiter = registry.get(name);
            assertThat(limiter.tryAcquire("k").allowed()).as(name).isTrue();
            assertThat(limiter.tryAcquire("k").allowed()).as(name).isTrue();
            assertThat(limiter.tryAcquire("k").allowed()).as(name).isFalse();
        }
    }

    @Test
    void unknownNameGivesAClearMessageListingTheKnownOnes() {
        RateLimiterProperties properties = new RateLimiterProperties();
        properties.getLimiters().put("fixed", window(Algorithm.FIXED_WINDOW));
        InMemoryRateLimiterRegistry registry = InMemoryRateLimiterRegistry.fromProperties(properties, ticker);

        assertThat(registry.find("nope")).isEmpty();
        assertThatThrownBy(() -> registry.get("nope"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No rate limiter named 'nope'")
                .hasMessageContaining("[fixed]")
                .hasMessageContaining("ratelimit.limiters.nope");
    }

    @Test
    void customIdleTimeoutIsPassedThroughAndValidatedByTheCore() {
        RateLimiterProperties properties = new RateLimiterProperties();
        LimiterProperties tooShort = window(Algorithm.FIXED_WINDOW);
        tooShort.setIdleTimeout(Duration.ofSeconds(1)); // shorter than the 10 s window

        properties.getLimiters().put("fixed", tooShort);

        assertThatThrownBy(() -> InMemoryRateLimiterRegistry.fromProperties(properties, ticker))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idleTimeout");
    }

    private static LimiterProperties window(Algorithm algorithm) {
        LimiterProperties limiter = new LimiterProperties();
        limiter.setAlgorithm(algorithm);
        limiter.setLimit(2);
        limiter.setWindow(Duration.ofSeconds(10));
        return limiter;
    }
}
