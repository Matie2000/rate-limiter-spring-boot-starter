package dev.yefymovych.ratelimit.starter;

import dev.yefymovych.ratelimit.core.RateLimiter;
import java.util.Optional;
import java.util.Set;

/**
 * Looks up the limiter behind a {@link RateLimit#name()}. Define your own bean of this type to
 * replace the default, for example to build limiters from a database or to add metrics.
 */
public interface RateLimiterRegistry {

    /** Returns the limiter with this name, if there is one. */
    Optional<RateLimiter> find(String name);

    /** The names of all known limiters, used in error messages. */
    Set<String> names();

    /**
     * Returns the limiter with this name.
     *
     * @throws IllegalArgumentException with a message that lists the known names
     */
    default RateLimiter get(String name) {
        return find(name).orElseThrow(() -> new IllegalArgumentException(
                "No rate limiter named '" + name + "' is configured. Known limiters: " + names()
                        + ". Define it under ratelimit.limiters." + name + " in your configuration."));
    }
}
