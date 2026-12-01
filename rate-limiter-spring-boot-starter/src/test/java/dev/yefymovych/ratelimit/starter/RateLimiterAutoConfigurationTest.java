package dev.yefymovych.ratelimit.starter;

import static org.assertj.core.api.Assertions.assertThat;

import dev.yefymovych.ratelimit.core.FakeTicker;
import dev.yefymovych.ratelimit.core.Ticker;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class RateLimiterAutoConfigurationTest {

    private static final AutoConfigurations AUTO_CONFIG = AutoConfigurations.of(RateLimiterAutoConfiguration.class);

    private final WebApplicationContextRunner webRunner = new WebApplicationContextRunner()
            .withConfiguration(AUTO_CONFIG);

    @Test
    void isActiveByDefaultInAServletWebApplication() {
        webRunner.run(context -> {
            assertThat(context).hasSingleBean(RateLimiterRegistry.class);
            assertThat(context).hasSingleBean(KeyResolver.class);
            assertThat(context).hasSingleBean(RateLimitInterceptor.class);
            assertThat(context).hasSingleBean(RateLimitAnnotationValidator.class);
            assertThat(context).hasSingleBean(Ticker.class);
        });
    }

    @Test
    void isOffWhenDisabledByProperty() {
        webRunner.withPropertyValues("ratelimit.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(RateLimiterRegistry.class);
            assertThat(context).doesNotHaveBean(RateLimitInterceptor.class);
        });
    }

    @Test
    void isNotActiveOutsideAWebApplication() {
        new ApplicationContextRunner().withConfiguration(AUTO_CONFIG).run(context ->
                assertThat(context).doesNotHaveBean(RateLimiterRegistry.class));
    }

    @Test
    void propertiesAreBoundFromConfiguration() {
        webRunner.withPropertyValues(
                "ratelimit.trust-forwarded-for=true",
                "ratelimit.limiters.api.algorithm=fixed-window",
                "ratelimit.limiters.api.limit=5",
                "ratelimit.limiters.api.window=10s",
                "ratelimit.limiters.burst.algorithm=token-bucket",
                "ratelimit.limiters.burst.capacity=20",
                "ratelimit.limiters.burst.refill-per-second=2.5",
                "ratelimit.limiters.burst.idle-timeout=1h").run(context -> {
            RateLimiterProperties properties = context.getBean(RateLimiterProperties.class);

            assertThat(properties.isEnabled()).isTrue();
            assertThat(properties.isTrustForwardedFor()).isTrue();
            assertThat(properties.getLimiters()).containsOnlyKeys("api", "burst");

            RateLimiterProperties.LimiterProperties api = properties.getLimiters().get("api");
            assertThat(api.getAlgorithm()).isEqualTo(Algorithm.FIXED_WINDOW);
            assertThat(api.getLimit()).isEqualTo(5);
            assertThat(api.getWindow()).isEqualTo(Duration.ofSeconds(10));

            RateLimiterProperties.LimiterProperties burst = properties.getLimiters().get("burst");
            assertThat(burst.getAlgorithm()).isEqualTo(Algorithm.TOKEN_BUCKET);
            assertThat(burst.getCapacity()).isEqualTo(20);
            assertThat(burst.getRefillPerSecond()).isEqualTo(2.5);
            assertThat(burst.getIdleTimeout()).isEqualTo(Duration.ofHours(1));

            assertThat(context.getBean(RateLimiterRegistry.class).names()).containsExactlyInAnyOrder("api", "burst");
        });
    }

    @Test
    void invalidConfigurationFailsStartupWithAReadableMessage() {
        webRunner.withPropertyValues(
                "ratelimit.limiters.broken.algorithm=fixed-window",
                "ratelimit.limiters.broken.limit=0").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure()))
                    .contains("Invalid rate limiter configuration")
                    .contains("ratelimit.limiters.broken.limit must be at least 1 but was 0")
                    .contains("ratelimit.limiters.broken.window is required");
        });
    }

    @Test
    void unknownAlgorithmNameFailsStartup() {
        webRunner.withPropertyValues(
                "ratelimit.limiters.api.algorithm=leaky-bucket",
                "ratelimit.limiters.api.limit=5",
                "ratelimit.limiters.api.window=10s").run(context -> {
            assertThat(context).hasFailed();
            assertThat(fullMessageChain(context.getStartupFailure())).contains("ratelimit.limiters.api.algorithm");
        });
    }

    @Test
    void userDefinedRegistryReplacesTheDefault() {
        RateLimiterRegistry custom = new RateLimiterRegistry() {
            @Override
            public Optional<dev.yefymovych.ratelimit.core.RateLimiter> find(String name) {
                return Optional.empty();
            }

            @Override
            public Set<String> names() {
                return Set.of();
            }
        };
        webRunner.withBean(RateLimiterRegistry.class, () -> custom).run(context ->
                assertThat(context.getBean(RateLimiterRegistry.class)).isSameAs(custom));
    }

    @Test
    void userDefinedKeyResolverAndTickerReplaceTheDefaults() {
        KeyResolver custom = (request, rateLimit) -> "fixed-key";
        FakeTicker fakeTicker = new FakeTicker();
        webRunner.withBean(KeyResolver.class, () -> custom).withBean(Ticker.class, () -> fakeTicker).run(context -> {
            assertThat(context.getBean(KeyResolver.class)).isSameAs(custom);
            assertThat(context.getBean(Ticker.class)).isSameAs(fakeTicker);
        });
    }

    @Test
    void annotationNamingAnUnconfiguredLimiterFailsStartup() {
        webRunner.withUserConfiguration(WebMvcSetup.class, TypoController.class).run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure()))
                    .contains("TypoController")
                    .contains("'serch'")
                    .contains("not configured")
                    .contains("ratelimit.limiters.serch");
        });
    }

    @Test
    void headerKeyWithoutAHeaderNameFailsStartup() {
        webRunner.withUserConfiguration(WebMvcSetup.class, MissingHeaderNameController.class)
                .withPropertyValues(
                        "ratelimit.limiters.search.algorithm=token-bucket",
                        "ratelimit.limiters.search.capacity=3",
                        "ratelimit.limiters.search.refill-per-second=1").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootMessage(context.getStartupFailure())).contains("key = HEADER").contains("header");
        });
    }

    @Test
    void correctlyAnnotatedControllerStartsUp() {
        webRunner.withUserConfiguration(WebMvcSetup.class, GoodController.class)
                .withPropertyValues(
                        "ratelimit.limiters.search.algorithm=sliding-window",
                        "ratelimit.limiters.search.limit=3",
                        "ratelimit.limiters.search.window=1m").run(context ->
                assertThat(context).hasNotFailed());
    }

    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.getMessage();
    }

    private static String fullMessageChain(Throwable failure) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            all.append(t.getMessage()).append('\n');
        }
        return all.toString();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    static class WebMvcSetup {
    }

    @Controller
    static class TypoController {
        @GetMapping("/search")
        @ResponseBody
        @RateLimit(name = "serch")
        String search() {
            return "ok";
        }
    }

    @Controller
    static class MissingHeaderNameController {
        @GetMapping("/search")
        @ResponseBody
        @RateLimit(name = "search", key = KeyType.HEADER)
        String search() {
            return "ok";
        }
    }

    @Controller
    static class GoodController {
        @GetMapping("/search")
        @ResponseBody
        @RateLimit(name = "search", key = KeyType.HEADER, header = "X-Api-Key")
        String search() {
            return "ok";
        }
    }
}
