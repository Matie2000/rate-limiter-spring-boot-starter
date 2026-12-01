package dev.yefymovych.ratelimit.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The only tests in the project that use the real clock (and the only place that sleeps). Everything
 * else uses a fake ticker. They exist to prove that the default {@link Ticker#system()} wiring works.
 */
@Tag("real-clock")
class RealClockSmokeTest {

    @Test
    void windowRolloverWorksWithTheSystemClock() throws InterruptedException {
        Duration window = Duration.ofMillis(200);
        RateLimiter limiter = new FixedWindowRateLimiter(1, window);

        assertThat(limiter.tryAcquire("client").allowed()).isTrue();
        assertThat(limiter.tryAcquire("client").allowed()).isFalse();

        Thread.sleep(window.toMillis() + 50); // longer than a whole window, so a rollover must have happened

        assertThat(limiter.tryAcquire("client").allowed()).isTrue();
    }
}
