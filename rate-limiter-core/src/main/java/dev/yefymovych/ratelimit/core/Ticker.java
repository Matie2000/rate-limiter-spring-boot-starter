package dev.yefymovych.ratelimit.core;

/**
 * A source of time in nanoseconds.
 *
 * <p>The limiters never call {@link System#nanoTime()} directly. They ask a {@code Ticker}, so tests
 * can plug in a fake clock that they move by hand. That makes every test deterministic and means
 * no test has to sleep.
 *
 * <p>Like {@link System#nanoTime()}, the value has no meaning on its own: only the difference
 * between two readings is meaningful. It is not wall-clock time.
 */
@FunctionalInterface
public interface Ticker {

    /** Returns the current time in nanoseconds. Must never go backwards. */
    long nanoTime();

    /** The real clock, backed by {@link System#nanoTime()}. This is the default everywhere. */
    static Ticker system() {
        return System::nanoTime;
    }
}
