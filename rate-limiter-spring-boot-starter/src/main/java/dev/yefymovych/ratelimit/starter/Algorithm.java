package dev.yefymovych.ratelimit.starter;

/**
 * The algorithms that can be selected with {@code ratelimit.limiters.<name>.algorithm}.
 * In configuration files they are written in kebab case, for example {@code token-bucket}.
 */
public enum Algorithm {

    /** See {@link dev.yefymovych.ratelimit.core.FixedWindowRateLimiter}. */
    FIXED_WINDOW("fixed-window"),

    /** See {@link dev.yefymovych.ratelimit.core.SlidingWindowRateLimiter}. */
    SLIDING_WINDOW("sliding-window"),

    /** See {@link dev.yefymovych.ratelimit.core.TokenBucketRateLimiter}. */
    TOKEN_BUCKET("token-bucket");

    private final String configName;

    Algorithm(String configName) {
        this.configName = configName;
    }

    /** The spelling used in configuration files. */
    public String configName() {
        return configName;
    }
}
