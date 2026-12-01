package dev.yefymovych.ratelimit.starter;

import dev.yefymovych.ratelimit.core.Ticker;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Wires the rate limiter into a Spring MVC application. It is registered in
 * {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}, which is
 * how Spring Boot discovers it without any {@code @Import} in the user's code.
 *
 * <p>Every bean is {@link ConditionalOnMissingBean}: define a bean of the same type in your
 * application and yours is used instead of the default.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = Type.SERVLET)
@ConditionalOnClass(WebMvcConfigurer.class)
@ConditionalOnProperty(prefix = "ratelimit", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(RateLimiterProperties.class)
public class RateLimiterAutoConfiguration {

    /** The real clock. A test can define its own {@link Ticker} bean to control time. */
    @Bean
    @ConditionalOnMissingBean
    public Ticker rateLimiterTicker() {
        return Ticker.system();
    }

    @Bean
    @ConditionalOnMissingBean
    public RateLimiterRegistry rateLimiterRegistry(RateLimiterProperties properties, Ticker ticker) {
        return InMemoryRateLimiterRegistry.fromProperties(properties, ticker);
    }

    @Bean
    @ConditionalOnMissingBean
    public KeyResolver rateLimitKeyResolver(RateLimiterProperties properties) {
        return new DefaultKeyResolver(properties.isTrustForwardedFor());
    }

    @Bean
    @ConditionalOnMissingBean
    public RateLimitInterceptor rateLimitInterceptor(RateLimiterRegistry registry, KeyResolver keyResolver) {
        return new RateLimitInterceptor(registry, keyResolver);
    }

    @Bean
    public RateLimitAnnotationValidator rateLimitAnnotationValidator(
            RateLimiterRegistry registry, ObjectProvider<RequestMappingHandlerMapping> handlerMappings) {
        return new RateLimitAnnotationValidator(registry, handlerMappings);
    }

    /** Adds the interceptor to Spring MVC. */
    @Bean
    public WebMvcConfigurer rateLimitWebMvcConfigurer(RateLimitInterceptor interceptor) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(interceptor);
            }
        };
    }
}
