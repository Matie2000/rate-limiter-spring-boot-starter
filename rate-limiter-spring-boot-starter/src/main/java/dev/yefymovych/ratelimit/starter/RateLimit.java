package dev.yefymovych.ratelimit.starter;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Limits the rate of requests handled by a controller method (or by every method of a controller
 * class). A method-level annotation wins over a class-level one.
 *
 * <p>The limiter itself is configured by name under {@code ratelimit.limiters.<name>}. A name that
 * is not configured makes the application fail at startup, see {@link RateLimitAnnotationValidator}.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {

    /** Name of the limiter in the {@code ratelimit.limiters} configuration. */
    String name();

    /** What to count requests per. Defaults to the client IP. */
    KeyType key() default KeyType.IP;

    /** Header whose value is the key. Required when {@link #key()} is {@link KeyType#HEADER}. */
    String header() default "";
}
