package dev.yefymovych.ratelimit.starter;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Turns a request into the key that is rate limited. Define your own bean of this type to replace
 * the default, for example to limit per authenticated user.
 */
@FunctionalInterface
public interface KeyResolver {

    /**
     * @param request   the incoming request
     * @param rateLimit the annotation that applies to it, saying which kind of key is wanted
     * @return the key; never {@code null}
     */
    String resolve(HttpServletRequest request, RateLimit rateLimit);
}
