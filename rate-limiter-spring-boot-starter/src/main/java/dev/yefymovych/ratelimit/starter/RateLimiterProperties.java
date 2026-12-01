package dev.yefymovych.ratelimit.starter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration under the {@code ratelimit} prefix.
 *
 * <p>Validation is done by hand in {@link #validate()} instead of with Bean Validation annotations.
 * The rules depend on the algorithm (a token bucket needs {@code capacity}, a window needs
 * {@code limit}), which is awkward to express with annotations, and doing it ourselves avoids an
 * extra dependency and lets the message name the exact property that is wrong.
 */
@ConfigurationProperties(prefix = "ratelimit")
public class RateLimiterProperties implements InitializingBean {

    /** Master switch. When false, the starter registers nothing and no request is limited. */
    private boolean enabled = true;

    /**
     * Whether to take the client IP from the X-Forwarded-For header instead of the socket address.
     * Enable it only when the application runs behind a reverse proxy that you control.
     */
    private boolean trustForwardedFor = false;

    /** The named limiters. Controllers refer to them with {@code @RateLimit(name = "...")}. */
    private Map<String, LimiterProperties> limiters = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isTrustForwardedFor() {
        return trustForwardedFor;
    }

    public void setTrustForwardedFor(boolean trustForwardedFor) {
        this.trustForwardedFor = trustForwardedFor;
    }

    public Map<String, LimiterProperties> getLimiters() {
        return limiters;
    }

    public void setLimiters(Map<String, LimiterProperties> limiters) {
        this.limiters = limiters;
    }

    /** Called by Spring right after binding, so a bad configuration stops the application at startup. */
    @Override
    public void afterPropertiesSet() {
        validate();
    }

    /**
     * Checks every limiter and reports <em>all</em> problems at once, so the developer does not
     * have to fix and restart one error at a time.
     *
     * @throws InvalidRateLimitConfigurationException if anything is wrong
     */
    void validate() {
        List<String> problems = new ArrayList<>();
        limiters.forEach((name, limiter) -> limiter.collectProblems("ratelimit.limiters." + name, problems));
        if (!problems.isEmpty()) {
            throw new InvalidRateLimitConfigurationException(problems);
        }
    }

    /** Settings of one named limiter. Which fields apply depends on the {@link #algorithm}. */
    public static class LimiterProperties {

        /** Algorithm to use: fixed-window, sliding-window or token-bucket. Required. */
        private Algorithm algorithm;

        /** Requests allowed per window. Required for fixed-window and sliding-window. */
        private Integer limit;

        /** Window length, for example 10s or 1m. Required for fixed-window and sliding-window. */
        private Duration window;

        /** Maximum burst size. Required for token-bucket. */
        private Integer capacity;

        /** Tokens added per second, may be fractional (0.5 = one token every 2 s). Required for token-bucket. */
        private Double refillPerSecond;

        /**
         * How long a key may stay unused before its state is dropped. Optional; the default is
         * twice the window (or twice the time to refill an empty bucket).
         */
        private Duration idleTimeout;

        public Algorithm getAlgorithm() {
            return algorithm;
        }

        public void setAlgorithm(Algorithm algorithm) {
            this.algorithm = algorithm;
        }

        public Integer getLimit() {
            return limit;
        }

        public void setLimit(Integer limit) {
            this.limit = limit;
        }

        public Duration getWindow() {
            return window;
        }

        public void setWindow(Duration window) {
            this.window = window;
        }

        public Integer getCapacity() {
            return capacity;
        }

        public void setCapacity(Integer capacity) {
            this.capacity = capacity;
        }

        public Double getRefillPerSecond() {
            return refillPerSecond;
        }

        public void setRefillPerSecond(Double refillPerSecond) {
            this.refillPerSecond = refillPerSecond;
        }

        public Duration getIdleTimeout() {
            return idleTimeout;
        }

        public void setIdleTimeout(Duration idleTimeout) {
            this.idleTimeout = idleTimeout;
        }

        void collectProblems(String path, List<String> problems) {
            if (algorithm == null) {
                String choices = Arrays.stream(Algorithm.values()).map(Algorithm::configName)
                        .collect(Collectors.joining(", "));
                problems.add(path + ".algorithm is required (one of: " + choices + ")");
                return;
            }
            switch (algorithm) {
                case FIXED_WINDOW, SLIDING_WINDOW -> {
                    requireAtLeastOne(path + ".limit", limit, problems);
                    requirePositive(path + ".window", window, problems);
                    rejectIfSet(path + ".capacity", capacity, algorithm, problems);
                    rejectIfSet(path + ".refill-per-second", refillPerSecond, algorithm, problems);
                }
                case TOKEN_BUCKET -> {
                    requireAtLeastOne(path + ".capacity", capacity, problems);
                    if (refillPerSecond == null) {
                        problems.add(path + ".refill-per-second is required for token-bucket");
                    } else if (!(refillPerSecond > 0) || Double.isInfinite(refillPerSecond)) {
                        problems.add(path + ".refill-per-second must be a positive number but was " + refillPerSecond);
                    }
                    rejectIfSet(path + ".limit", limit, algorithm, problems);
                    rejectIfSet(path + ".window", window, algorithm, problems);
                }
            }
            if (idleTimeout != null && (idleTimeout.isZero() || idleTimeout.isNegative())) {
                problems.add(path + ".idle-timeout must be positive but was " + idleTimeout);
            }
        }

        private static void requireAtLeastOne(String property, Integer value, List<String> problems) {
            if (value == null) {
                problems.add(property + " is required");
            } else if (value < 1) {
                problems.add(property + " must be at least 1 but was " + value);
            }
        }

        private static void requirePositive(String property, Duration value, List<String> problems) {
            if (value == null) {
                problems.add(property + " is required");
            } else if (value.isZero() || value.isNegative()) {
                problems.add(property + " must be positive but was " + value);
            }
        }

        /** A setting that the chosen algorithm ignores is most likely a mistake, so it is reported. */
        private static void rejectIfSet(String property, Object value, Algorithm algorithm, List<String> problems) {
            if (value != null) {
                problems.add(property + " is not used by " + algorithm.configName() + " and must be removed");
            }
        }
    }
}
