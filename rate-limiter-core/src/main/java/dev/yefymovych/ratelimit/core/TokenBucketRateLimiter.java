package dev.yefymovych.ratelimit.core;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Token bucket: every key owns a bucket that holds up to {@code capacity} tokens. A request takes
 * one token; tokens flow back in at a constant {@code refillPerSecond}. A new bucket starts full.
 *
 * <p>The bucket is not refilled by a timer. Whenever a request arrives we compute how much time
 * passed since the last request and add the matching number of tokens (capped at the capacity).
 *
 * <p><b>Trade-off.</b> It allows <em>controlled bursts</em>: a client that has been quiet can send
 * {@code capacity} requests at once, then is held to the refill rate. That is friendly to real
 * clients, whose traffic is bursty, while still bounding the long-term average. The refill rate and
 * the burst size are two independent settings, which the window algorithms cannot express. The
 * price is a double and a timestamp per key, and the Decision's {@code limit} means "burst size"
 * rather than "requests per period".
 *
 * <p>Tokens are fractional ({@code double}): at 0.5 tokens per second, after one second a bucket holds
 * half a token and the request is still rejected; after two seconds it holds a whole one.
 *
 * <p><b>Thread safety.</b> State is changed only inside {@link ConcurrentHashMap#compute}, which is
 * atomic per key; refill and token removal therefore happen as one step.
 */
public final class TokenBucketRateLimiter implements RateLimiter {

    private static final double NANOS_PER_SECOND = 1_000_000_000.0;

    private final int capacity;
    private final double refillPerSecond;
    private final Ticker ticker;
    private final IdleSweeper sweeper;
    private final ConcurrentHashMap<String, BucketState> states = new ConcurrentHashMap<>();

    /** Creates a limiter with the real clock; idle buckets are forgotten after twice the refill time. */
    public TokenBucketRateLimiter(int capacity, double refillPerSecond) {
        this(capacity, refillPerSecond, defaultIdleTimeout(capacity, refillPerSecond), Ticker.system());
    }

    /**
     * @param capacity        maximum tokens in a bucket, i.e. the largest possible burst; at least 1
     * @param refillPerSecond tokens added per second; positive, may be fractional
     * @param idleTimeout     how long a key may stay unused before its state is dropped; must be at
     *                        least the time an empty bucket needs to fill up again. A bucket that
     *                        idle is full anyway, so dropping it loses nothing
     * @param ticker          time source
     */
    public TokenBucketRateLimiter(int capacity, double refillPerSecond, Duration idleTimeout, Ticker ticker) {
        this.capacity = Preconditions.requireAtLeastOne(capacity, "capacity");
        this.refillPerSecond = Preconditions.requirePositive(refillPerSecond, "refillPerSecond");
        long idleNanos = Preconditions.requirePositiveNanos(idleTimeout, "idleTimeout");
        Preconditions.requireAtLeast(idleNanos, fullRefillNanos(capacity, refillPerSecond),
                "idleTimeout", "the time to refill an empty bucket");
        this.ticker = Objects.requireNonNull(ticker, "ticker must not be null");
        this.sweeper = new IdleSweeper(idleNanos, ticker.nanoTime());
    }

    @Override
    public Decision tryAcquire(String key) {
        Objects.requireNonNull(key, "key must not be null");
        long now = ticker.nanoTime();
        sweeper.sweepIfDue(states, state -> state.lastRefillNanos, now);

        Decision[] decision = new Decision[1];
        states.compute(key, (k, existing) -> {
            BucketState state = existing != null ? existing : new BucketState(capacity, now);
            refill(state, now);

            if (state.tokens >= 1.0) {
                state.tokens -= 1.0;
                decision[0] = Decision.permit(capacity, (int) Math.floor(state.tokens));
            } else {
                double missingTokens = 1.0 - state.tokens;
                long waitNanos = (long) Math.ceil(missingTokens * NANOS_PER_SECOND / refillPerSecond);
                decision[0] = Decision.reject(capacity, Duration.ofNanos(waitNanos));
            }
            return state;
        });
        return decision[0];
    }

    /** Number of keys currently tracked. Useful for monitoring and for the eviction tests. */
    public int trackedKeyCount() {
        return states.size();
    }

    private void refill(BucketState state, long now) {
        long elapsedNanos = now - state.lastRefillNanos;
        if (elapsedNanos > 0) {
            // Multiply first, divide last: 2e9 ns * 0.5 / 1e9 is exactly 1.0, which keeps the
            // arithmetic exact for the usual round numbers.
            double added = elapsedNanos * refillPerSecond / NANOS_PER_SECOND;
            state.tokens = Math.min(capacity, state.tokens + added);
            state.lastRefillNanos = now;
        }
    }

    private static long fullRefillNanos(int capacity, double refillPerSecond) {
        double nanos = capacity / refillPerSecond * NANOS_PER_SECOND;
        return nanos >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) Math.ceil(nanos);
    }

    private static Duration defaultIdleTimeout(int capacity, double refillPerSecond) {
        Preconditions.requireAtLeastOne(capacity, "capacity");
        Preconditions.requirePositive(refillPerSecond, "refillPerSecond");
        long nanos = fullRefillNanos(capacity, refillPerSecond);
        return Duration.ofNanos(nanos > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : nanos * 2);
    }

    /** Mutable per-key state. Only touched inside {@code compute}, which holds the key's lock. */
    private static final class BucketState {
        double tokens;
        long lastRefillNanos; // also serves as "last access", because every request refills

        BucketState(double tokens, long lastRefillNanos) {
            this.tokens = tokens;
            this.lastRefillNanos = lastRefillNanos;
        }
    }
}
