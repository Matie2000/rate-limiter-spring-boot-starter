package dev.yefymovych.ratelimit.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Many threads hit the same key at the same moment. The ticker is frozen, so no time passes and
 * the number of allowed requests must be exactly the limit. If the check-then-increment steps
 * were not atomic, some runs would let more than the limit through.
 */
class ConcurrencyTest {

    private static final int LIMIT = 100;
    private static final int THREADS = 32;
    private static final int ATTEMPTS_PER_THREAD = 200; // 6,400 attempts for 100 permits

    private final FakeTicker frozenTicker = new FakeTicker();

    @Test
    void fixedWindowAllowsExactlyTheLimit() throws Exception {
        RateLimiter limiter = new FixedWindowRateLimiter(LIMIT, Duration.ofMinutes(1), Duration.ofMinutes(2), frozenTicker);

        assertThat(hammer(limiter, List.of("shared"))).isEqualTo(LIMIT);
    }

    @Test
    void slidingWindowAllowsExactlyTheLimit() throws Exception {
        RateLimiter limiter = new SlidingWindowRateLimiter(LIMIT, Duration.ofMinutes(1), Duration.ofMinutes(2), frozenTicker);

        assertThat(hammer(limiter, List.of("shared"))).isEqualTo(LIMIT);
    }

    @Test
    void tokenBucketAllowsExactlyTheCapacity() throws Exception {
        RateLimiter limiter = new TokenBucketRateLimiter(LIMIT, 1.0, Duration.ofMinutes(10), frozenTicker);

        assertThat(hammer(limiter, List.of("shared"))).isEqualTo(LIMIT);
    }

    @Test
    void severalKeysAreLimitedIndependentlyUnderLoad() throws Exception {
        RateLimiter limiter = new FixedWindowRateLimiter(LIMIT, Duration.ofMinutes(1), Duration.ofMinutes(2), frozenTicker);
        List<String> keys = List.of("a", "b", "c", "d");

        // Threads spread their attempts over four keys; each key may admit exactly LIMIT requests.
        assertThat(hammer(limiter, keys)).isEqualTo(LIMIT * keys.size());
    }

    /** Runs all threads at once (released by a latch) and returns the total number of allowed requests. */
    private int hammer(RateLimiter limiter, List<String> keys) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch ready = new CountDownLatch(THREADS);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger allowed = new AtomicInteger();

            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                int threadNumber = t;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    for (int i = 0; i < ATTEMPTS_PER_THREAD; i++) {
                        String key = keys.get((threadNumber + i) % keys.size());
                        if (limiter.tryAcquire(key).allowed()) {
                            allowed.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("all threads started").isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS); // rethrows any exception from a worker thread
            }
            return allowed.get();
        } finally {
            executor.shutdownNow();
        }
    }
}
