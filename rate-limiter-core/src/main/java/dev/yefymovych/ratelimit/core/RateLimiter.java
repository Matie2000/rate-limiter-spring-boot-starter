package dev.yefymovych.ratelimit.core;

/**
 * Decides whether a request identified by a key (a client IP, an API key, ...) may proceed.
 *
 * <p>Implementations are thread-safe and keep their state in memory, separately for every key.
 */
public interface RateLimiter {

    /**
     * Counts one request for {@code key} and says whether it is allowed.
     *
     * <p>A rejected request does not use up any quota, so clients that keep retrying do not
     * extend their own penalty.
     *
     * @param key identifies the caller; must not be {@code null}
     * @return the outcome, including how much quota is left and when to retry
     */
    Decision tryAcquire(String key);
}
