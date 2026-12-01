package dev.yefymovych.ratelimit.starter;

import dev.yefymovych.ratelimit.core.FixedWindowRateLimiter;
import dev.yefymovych.ratelimit.core.RateLimiter;
import dev.yefymovych.ratelimit.core.SlidingWindowRateLimiter;
import dev.yefymovych.ratelimit.core.Ticker;
import dev.yefymovych.ratelimit.core.TokenBucketRateLimiter;
import dev.yefymovych.ratelimit.starter.RateLimiterProperties.LimiterProperties;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The default registry: builds one in-memory limiter per entry of {@code ratelimit.limiters}. */
public class InMemoryRateLimiterRegistry implements RateLimiterRegistry {

    private final Map<String, RateLimiter> limiters;

    public InMemoryRateLimiterRegistry(Map<String, RateLimiter> limiters) {
        this.limiters = Map.copyOf(limiters);
    }

    /** Builds the registry from validated properties. */
    public static InMemoryRateLimiterRegistry fromProperties(RateLimiterProperties properties, Ticker ticker) {
        Map<String, RateLimiter> built = new LinkedHashMap<>();
        properties.getLimiters().forEach((name, config) -> built.put(name, createLimiter(config, ticker)));
        return new InMemoryRateLimiterRegistry(built);
    }

    @Override
    public Optional<RateLimiter> find(String name) {
        return Optional.ofNullable(limiters.get(name));
    }

    @Override
    public Set<String> names() {
        return limiters.keySet();
    }

    private static RateLimiter createLimiter(LimiterProperties config, Ticker ticker) {
        return switch (config.getAlgorithm()) {
            case FIXED_WINDOW -> new FixedWindowRateLimiter(config.getLimit(), config.getWindow(),
                    idleTimeoutOrDefault(config, config.getWindow()), ticker);
            case SLIDING_WINDOW -> new SlidingWindowRateLimiter(config.getLimit(), config.getWindow(),
                    idleTimeoutOrDefault(config, config.getWindow()), ticker);
            case TOKEN_BUCKET -> {
                double secondsToFill = config.getCapacity() / config.getRefillPerSecond();
                Duration timeToFill = Duration.ofNanos((long) Math.ceil(secondsToFill * 1_000_000_000L));
                yield new TokenBucketRateLimiter(config.getCapacity(), config.getRefillPerSecond(),
                        idleTimeoutOrDefault(config, timeToFill), ticker);
            }
        };
    }

    /** Twice the natural period is the smallest default that is safe for every algorithm. */
    private static Duration idleTimeoutOrDefault(LimiterProperties config, Duration naturalPeriod) {
        return config.getIdleTimeout() != null ? config.getIdleTimeout() : naturalPeriod.multipliedBy(2);
    }
}
