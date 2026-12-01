package dev.yefymovych.ratelimit.starter;

import java.util.List;

/** Thrown at startup when the {@code ratelimit.*} configuration is wrong. The message lists every problem. */
public class InvalidRateLimitConfigurationException extends IllegalStateException {

    public InvalidRateLimitConfigurationException(List<String> problems) {
        super("Invalid rate limiter configuration:" + System.lineSeparator()
                + String.join(System.lineSeparator(), problems.stream().map(p -> " - " + p).toList()));
    }
}
