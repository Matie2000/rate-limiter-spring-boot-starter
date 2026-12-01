package dev.yefymovych.ratelimit.core;

import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToLongFunction;

/**
 * Removes the state of keys that have not been used for a while, so that the map of a limiter
 * cannot grow forever when clients keep arriving with new keys (for example random API keys).
 *
 * <p>There is no background thread. The limiters call {@link #sweepIfDue} on every request and the
 * sweeper only does real work once per {@code idleTimeout}. That keeps the library free of threads
 * to start and stop, at the price of one occasional O(number of keys) pass on a request thread.
 * A key is therefore removed between {@code idleTimeout} and {@code 2 * idleTimeout} after its
 * last use.
 */
final class IdleSweeper {

    private final long idleNanos;
    private final AtomicLong nextSweepAt;

    IdleSweeper(long idleNanos, long nowNanos) {
        this.idleNanos = idleNanos;
        this.nextSweepAt = new AtomicLong(nowNanos + idleNanos);
    }

    <S> void sweepIfDue(ConcurrentMap<String, S> states, ToLongFunction<S> lastAccessNanos, long nowNanos) {
        long dueAt = nextSweepAt.get();
        // Compare by subtraction, never with "<": nanoTime values may wrap around.
        if (nowNanos - dueAt < 0) {
            return;
        }
        // If several threads notice at once, only the one that wins this swap does the sweep.
        if (!nextSweepAt.compareAndSet(dueAt, nowNanos + idleNanos)) {
            return;
        }
        for (String key : states.keySet()) {
            // computeIfPresent runs atomically for this key, so a request that is updating the
            // same key at this moment can never have its fresh state deleted underneath it.
            states.computeIfPresent(key, (k, state) ->
                    nowNanos - lastAccessNanos.applyAsLong(state) > idleNanos ? null : state);
        }
    }
}
