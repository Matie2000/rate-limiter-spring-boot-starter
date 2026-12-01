package dev.yefymovych.ratelimit.starter;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.util.StringUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Fail-fast check, run once when the application context has started: every {@link RateLimit}
 * on a controller must name a configured limiter, and {@code KeyType.HEADER} must name a header.
 *
 * <p>Failing at startup (instead of on the first request) was chosen because a typo in a limiter name
 * would otherwise silently disable protection of that endpoint until someone happens to call it.
 * The interceptor still checks again on each request as a safety net for custom registries.
 */
public class RateLimitAnnotationValidator implements SmartInitializingSingleton {

    private final RateLimiterRegistry registry;
    private final ObjectProvider<RequestMappingHandlerMapping> handlerMappings;

    public RateLimitAnnotationValidator(RateLimiterRegistry registry,
                                        ObjectProvider<RequestMappingHandlerMapping> handlerMappings) {
        this.registry = registry;
        this.handlerMappings = handlerMappings;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<String> problems = new ArrayList<>();
        handlerMappings.orderedStream().forEach(mapping ->
                mapping.getHandlerMethods().values().forEach(method -> check(method, problems)));
        if (!problems.isEmpty()) {
            throw new InvalidRateLimitConfigurationException(problems);
        }
    }

    private void check(HandlerMethod handlerMethod, List<String> problems) {
        RateLimitAnnotations.find(handlerMethod).ifPresent(rateLimit -> {
            String where = "@RateLimit on " + handlerMethod.getShortLogMessage();
            if (registry.find(rateLimit.name()).isEmpty()) {
                problems.add(where + " refers to limiter '" + rateLimit.name() + "', which is not configured. "
                        + "Known limiters: " + registry.names() + ". Add it under ratelimit.limiters."
                        + rateLimit.name());
            }
            if (rateLimit.key() == KeyType.HEADER && !StringUtils.hasText(rateLimit.header())) {
                problems.add(where + " uses key = HEADER but does not set header = \"...\"");
            }
        });
    }
}
