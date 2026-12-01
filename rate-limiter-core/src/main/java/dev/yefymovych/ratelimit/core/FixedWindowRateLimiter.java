package dev.yefymovych.ratelimit.core;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed window counter: time is cut into back-to-back windows of equal length and every key gets
 * at most {@code limit} requests per window. When a new window starts, all counters start from zero.
 *
 * <p><b>Trade-off.</b> It is the simplest and cheapest algorithm: one counter and one window number
 * per key. Its weakness is the window boundary. A client can send {@code limit} requests in the
 * last moment of one window and {@code limit} more in the first moment of the next, so up to
 * {@code 2 * limit} requests pass within a very short time. Use it when that is acceptable, or
 * see {@link SlidingWindowRateLimiter} when it is not.
 *
 * <p>Windows are aligned to the moment the limiter was created (not to each key's first request),
 * so all keys share the same window boundaries.
 *
 * <p><b>Thread safety.</b> Per-key state lives in a {@link ConcurrentHashMap} and is only changed
 * inside {@link ConcurrentHashMap#compute}. {@code compute} runs the function atomically for that
 * key, so two threads can never both read the same counter and both increment it. Different keys
 * do not block each other. This is simpler to reason about than {@code AtomicInteger} plus window
 * checks, which would need a compare-and-set loop to reset the counter safely.
 */
public final class FixedWindowRateLimiter implements RateLimiter {

    private final int limit;
    private final long windowNanos;
    private final long originNanos;
    private final Ticker ticker;
    private final IdleSweeper sweeper;
    private final ConcurrentHashMap<String, WindowState> states = new ConcurrentHashMap<>();

    /** Creates a limiter with the real clock; idle keys are forgotten after twice the window. */
    public FixedWindowRateLimiter(int limit, Duration window) {
        this(limit, window, window.multipliedBy(2), Ticker.system());
    }

    /**
     * @param limit       requests allowed per key per window; at least 1
     * @param window      window length; positive
     * @param idleTimeout how long a key may stay unused before its state is dropped; at least one
     *                    window, because dropping state earlier would let a client escape its counter
     * @param ticker      time source
     */
    public FixedWindowRateLimiter(int limit, Duration window, Duration idleTimeout, Ticker ticker) {
        this.limit = Preconditions.requireAtLeastOne(limit, "limit");
        this.windowNanos = Preconditions.requirePositiveNanos(window, "window");
        long idleNanos = Preconditions.requirePositiveNanos(idleTimeout, "idleTimeout");
        Preconditions.requireAtLeast(idleNanos, windowNanos, "idleTimeout", "one window");
        this.ticker = Objects.requireNonNull(ticker, "ticker must not be null");
        this.originNanos = ticker.nanoTime();
        this.sweeper = new IdleSweeper(idleNanos, originNanos);
    }

    @Override
    public Decision tryAcquire(String key) {
        Objects.requireNonNull(key, "key must not be null");
        long now = ticker.nanoTime();
        sweeper.sweepIfDue(states, state -> state.lastAccessNanos, now);

        long windowIndex = Math.floorDiv(now - originNanos, windowNanos);
        // compute() cannot return a second value, so the decision is passed out through this array.
        Decision[] decision = new Decision[1];

        states.compute(key, (k, existing) -> {
            WindowState state = existing != null ? existing : new WindowState(windowIndex);
            if (state.windowIndex != windowIndex) {
                state.windowIndex = windowIndex; // a new window has started: forget the old count
                state.count = 0;
            }
            state.lastAccessNanos = now;

            if (state.count < limit) {
                state.count++;
                decision[0] = Decision.permit(limit, limit - state.count);
            } else {
                long windowEnd = originNanos + (windowIndex + 1) * windowNanos;
                decision[0] = Decision.reject(limit, Duration.ofNanos(windowEnd - now));
            }
            return state;
        });
        return decision[0];
    }

    /** Number of keys currently tracked. Useful for monitoring and for the eviction tests. */
    public int trackedKeyCount() {
        return states.size();
    }

    /** Mutable per-key state. Only touched inside {@code compute}, which holds the key's lock. */
    private static final class WindowState {
        long windowIndex;
        int count;
        long lastAccessNanos;

        WindowState(long windowIndex) {
            this.windowIndex = windowIndex;
        }
    }
}
