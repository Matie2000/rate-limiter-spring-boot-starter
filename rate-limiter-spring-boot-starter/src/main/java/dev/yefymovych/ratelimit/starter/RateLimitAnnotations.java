package dev.yefymovych.ratelimit.starter;

import java.util.Optional;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;

/** Finds the {@link RateLimit} that applies to a controller method. */
final class RateLimitAnnotations {

    private RateLimitAnnotations() {
    }

    /** The annotation on the method if present, otherwise the one on the controller class. */
    static Optional<RateLimit> find(HandlerMethod handlerMethod) {
        RateLimit onMethod = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), RateLimit.class);
        if (onMethod != null) {
            return Optional.of(onMethod);
        }
        return Optional.ofNullable(
                AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), RateLimit.class));
    }
}
