package dev.yefymovych.ratelimit.starter;

import dev.yefymovych.ratelimit.core.Decision;
import dev.yefymovych.ratelimit.core.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Enforces {@link RateLimit} before a controller method runs.
 *
 * <p>An interceptor (rather than a servlet filter) is used because it runs after Spring MVC has chosen
 * the controller method, so the annotation can be read from that method. Requests for handlers
 * without {@code @RateLimit} pass straight through.
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    static final String LIMIT_HEADER = "X-RateLimit-Limit";
    static final String REMAINING_HEADER = "X-RateLimit-Remaining";

    private final RateLimiterRegistry registry;
    private final KeyResolver keyResolver;

    public RateLimitInterceptor(RateLimiterRegistry registry, KeyResolver keyResolver) {
        this.registry = registry;
        this.keyResolver = keyResolver;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true; // static resources and the like are not controller methods
        }
        Optional<RateLimit> annotation = RateLimitAnnotations.find(handlerMethod);
        if (annotation.isEmpty()) {
            return true;
        }
        RateLimit rateLimit = annotation.get();

        // Throws a clear IllegalArgumentException if the name is not configured. The startup
        // validator normally catches that earlier; this is the safety net for custom registries.
        RateLimiter limiter = registry.get(rateLimit.name());
        Decision decision = limiter.tryAcquire(keyResolver.resolve(request, rateLimit));

        response.setHeader(LIMIT_HEADER, String.valueOf(decision.limit()));
        response.setHeader(REMAINING_HEADER, String.valueOf(decision.remaining()));
        if (decision.allowed()) {
            return true;
        }
        writeTooManyRequests(request, response, rateLimit.name(), decision);
        return false;
    }

    private void writeTooManyRequests(HttpServletRequest request, HttpServletResponse response,
                                      String limiterName, Decision decision) throws IOException {
        long retryAfterSeconds = secondsRoundedUp(decision.retryAfter());
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");

        // The body follows RFC 9457 (problem details). It is written by hand so the starter does not
        // depend on a particular JSON library; Spring Boot 3 and 4 ship different Jackson versions.
        String detail = "Rate limit '" + limiterName + "' exceeded. Retry after " + retryAfterSeconds + " seconds.";
        response.getWriter().write("{"
                + "\"type\":\"about:blank\","
                + "\"title\":\"Too Many Requests\","
                + "\"status\":429,"
                + "\"detail\":\"" + escapeJson(detail) + "\","
                + "\"instance\":\"" + escapeJson(request.getRequestURI()) + "\","
                + "\"retryAfterSeconds\":" + retryAfterSeconds
                + "}");
    }

    /**
     * Retry-After is whole seconds, so 1.2 s becomes 2: rounding down would invite the client back
     * too early. It is never below 1, because "0" would tell the client to retry immediately.
     */
    static long secondsRoundedUp(Duration duration) {
        long seconds = duration.plusNanos(999_999_999L).getSeconds();
        return Math.max(1, seconds);
    }

    private static String escapeJson(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (c < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) c));
                    } else {
                        escaped.append(c);
                    }
                }
            }
        }
        return escaped.toString();
    }
}
