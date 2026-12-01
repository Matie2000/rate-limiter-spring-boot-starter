package dev.yefymovych.ratelimit.core;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding window counter: like the fixed window it keeps one counter per window, but it also
 * remembers the counter of the previous window. The number of requests in "the last window length"
 * is estimated as
 *
 * <pre>
 *   estimate = previousCount * (1 - elapsedFractionOfCurrentWindow) + currentCount
 * </pre>
 *
 * <p>Example: the previous window had 10 requests, we are 30% into the current window and it has
 * 4 requests so far. The estimate is {@code 10 * 0.7 + 4 = 11}. A request is allowed while
 * {@code estimate + 1 <= limit}.
 *
 * <p><b>Trade-off.</b> The weight of the old window fades out linearly, so the 2x burst of the fixed
 * window at the boundary does not happen: right after a boundary the old requests still count almost
 * fully. The price is that the result is an <em>approximation</em>. It assumes the previous window's
 * requests were spread evenly, which they may not have been. Memory is still tiny (two counters per
 * key), unlike an exact sliding log that stores every request timestamp.
 *
 * <p><b>Thread safety.</b> Same approach as {@link FixedWindowRateLimiter}: state is changed only
 * inside {@link ConcurrentHashMap#compute}, which is atomic per key.
 */
public final class SlidingWindowRateLimiter implements RateLimiter {

    private final int limit;
    private final long windowNanos;
    private final long originNanos;
    private final Ticker ticker;
    private final IdleSweeper sweeper;
    private final ConcurrentHashMap<String, WindowState> states = new ConcurrentHashMap<>();

    /** Creates a limiter with the real clock; idle keys are forgotten after twice the window. */
    public SlidingWindowRateLimiter(int limit, Duration window) {
        this(limit, window, window.multipliedBy(2), Ticker.system());
    }

    /**
     * @param limit       requests allowed per key within any window-length period; at least 1
     * @param window      window length; positive
     * @param idleTimeout how long a key may stay unused before its state is dropped; at least two
     *                    windows, because the previous window still influences the estimate
     * @param ticker      time source
     */
    public SlidingWindowRateLimiter(int limit, Duration window, Duration idleTimeout, Ticker ticker) {
        this.limit = Preconditions.requireAtLeastOne(limit, "limit");
        this.windowNanos = Preconditions.requirePositiveNanos(window, "window");
        long idleNanos = Preconditions.requirePositiveNanos(idleTimeout, "idleTimeout");
        Preconditions.requireAtLeast(idleNanos, 2 * windowNanos, "idleTimeout", "two windows");
        this.ticker = Objects.requireNonNull(ticker, "ticker must not be null");
        this.originNanos = ticker.nanoTime();
        this.sweeper = new IdleSweeper(idleNanos, originNanos);
    }

    @Override
    public Decision tryAcquire(String key) {
        Objects.requireNonNull(key, "key must not be null");
        long now = ticker.nanoTime();
        sweeper.sweepIfDue(states, state -> state.lastAccessNanos, now);

        long sinceOrigin = now - originNanos;
        long windowIndex = Math.floorDiv(sinceOrigin, windowNanos);
        long elapsedInWindow = Math.floorMod(sinceOrigin, windowNanos);
        Decision[] decision = new Decision[1];

        states.compute(key, (k, existing) -> {
            WindowState state = existing != null ? existing : new WindowState(windowIndex);
            moveToWindow(state, windowIndex);
            state.lastAccessNanos = now;

            double previousWeight = 1.0 - (double) elapsedInWindow / windowNanos;
            double estimate = state.previousCount * previousWeight + state.currentCount;

            if (estimate + 1 <= limit) {
                state.currentCount++;
                int remaining = (int) Math.floor(limit - (estimate + 1));
                decision[0] = Decision.permit(limit, Math.max(0, remaining));
            } else {
                decision[0] = Decision.reject(limit, retryAfter(state, elapsedInWindow));
            }
            return state;
        });
        return decision[0];
    }

    /** Number of keys currently tracked. Useful for monitoring and for the eviction tests. */
    public int trackedKeyCount() {
        return states.size();
    }

    /** Rolls the counters forward when the key's last activity was in an earlier window. */
    private static void moveToWindow(WindowState state, long windowIndex) {
        if (windowIndex == state.windowIndex + 1) {
            state.previousCount = state.currentCount; // the window we were in becomes "previous"
            state.currentCount = 0;
        } else if (windowIndex > state.windowIndex + 1) {
            state.previousCount = 0; // at least one whole window passed without requests
            state.currentCount = 0;
        }
        state.windowIndex = windowIndex;
    }

    /**
     * Time until the estimate drops far enough for one more request, assuming nobody else sends
     * requests in the meantime.
     */
    private Duration retryAfter(WindowState state, long elapsedInWindow) {
        int slack = limit - state.currentCount - 1;
        long waitNanos;
        if (slack >= 0) {
            // The current window still has room, so the old window's weight is what blocks us.
            // We need previous * (1 - e / window) <= slack; solve for the elapsed time e. The
            // request was rejected, so previousCount > 0 here and the division is safe.
            double neededElapsed = windowNanos * (1.0 - slack / (double) state.previousCount);
            waitNanos = (long) Math.ceil(neededElapsed - elapsedInWindow);
        } else {
            // The current window is completely used up. Wait for the next window, in which this
            // window's count becomes "previous", and then for its weight to fade enough.
            double neededInNextWindow = windowNanos * (1.0 - (limit - 1.0) / state.currentCount);
            waitNanos = (windowNanos - elapsedInWindow) + (long) Math.ceil(neededInNextWindow);
        }
        // One extra nanosecond so that waiting exactly this long never lands a hair too early
        // because of floating-point rounding.
        return Duration.ofNanos(Math.max(1, waitNanos + 1));
    }

    /** Mutable per-key state. Only touched inside {@code compute}, which holds the key's lock. */
    private static final class WindowState {
        long windowIndex;
        int currentCount;
        int previousCount;
        long lastAccessNanos;

        WindowState(long windowIndex) {
            this.windowIndex = windowIndex;
        }
    }
}
