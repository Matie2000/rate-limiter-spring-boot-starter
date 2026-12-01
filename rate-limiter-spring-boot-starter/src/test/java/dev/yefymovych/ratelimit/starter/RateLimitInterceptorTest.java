package dev.yefymovych.ratelimit.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.yefymovych.ratelimit.core.Decision;
import dev.yefymovych.ratelimit.core.FakeTicker;
import dev.yefymovych.ratelimit.core.FixedWindowRateLimiter;
import dev.yefymovych.ratelimit.core.RateLimiter;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

class RateLimitInterceptorTest {

    private FakeTicker ticker;
    private RateLimitInterceptor interceptor;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() throws Exception {
        ticker = new FakeTicker();
        RateLimiter twoPerMinute = new FixedWindowRateLimiter(2, Duration.ofMinutes(1), Duration.ofMinutes(2), ticker);
        RateLimiterRegistry registry = new InMemoryRateLimiterRegistry(Map.of("two", twoPerMinute));
        interceptor = new RateLimitInterceptor(registry, new DefaultKeyResolver(false));
        request = new MockHttpServletRequest("GET", "/api/thing");
        request.setRemoteAddr("203.0.113.7");
        response = new MockHttpServletResponse();
    }

    @Test
    void handlersWithoutTheAnnotationAreNeverLimited() throws Exception {
        HandlerMethod unlimited = handler("unlimited");

        for (int i = 0; i < 20; i++) {
            assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), unlimited)).isTrue();
        }
    }

    @Test
    void nonControllerHandlersPassThrough() throws Exception {
        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();
    }

    @Test
    void allowedRequestsCarryTheRateLimitHeaders() throws Exception {
        assertThat(interceptor.preHandle(request, response, handler("limited"))).isTrue();

        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("2");
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("1");
        assertThat(response.getHeader("Retry-After")).isNull();
    }

    @Test
    void rejectedRequestGets429WithProblemDetailAndHeaders() throws Exception {
        interceptor.preHandle(request, new MockHttpServletResponse(), handler("limited"));
        interceptor.preHandle(request, new MockHttpServletResponse(), handler("limited"));
        ticker.advance(Duration.ofSeconds(20));

        boolean proceed = interceptor.preHandle(request, response, handler("limited"));

        assertThat(proceed).isFalse();
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getContentType()).startsWith("application/problem+json");
        assertThat(response.getHeader("Retry-After")).isEqualTo("40");
        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("2");
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(response.getContentAsString()).isEqualTo("{\"type\":\"about:blank\","
                + "\"title\":\"Too Many Requests\",\"status\":429,"
                + "\"detail\":\"Rate limit 'two' exceeded. Retry after 40 seconds.\","
                + "\"instance\":\"/api/thing\",\"retryAfterSeconds\":40}");
    }

    @Test
    void differentClientsAreLimitedSeparately() throws Exception {
        interceptor.preHandle(request, new MockHttpServletResponse(), handler("limited"));
        interceptor.preHandle(request, new MockHttpServletResponse(), handler("limited"));
        MockHttpServletRequest otherClient = new MockHttpServletRequest("GET", "/api/thing");
        otherClient.setRemoteAddr("203.0.113.8");

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), handler("limited"))).isFalse();
        assertThat(interceptor.preHandle(otherClient, new MockHttpServletResponse(), handler("limited"))).isTrue();
    }

    @Test
    void classLevelAnnotationAppliesToItsMethods() throws Exception {
        HandlerMethod method = new HandlerMethod(new ClassLevelController(), ClassLevelController.class.getDeclaredMethod("one"));

        interceptor.preHandle(request, new MockHttpServletResponse(), method);
        interceptor.preHandle(request, new MockHttpServletResponse(), method);

        assertThat(interceptor.preHandle(request, response, method)).isFalse();
    }

    @Test
    void methodLevelAnnotationOverridesTheClassLevelOne() throws Exception {
        RateLimiterRegistry registry = new InMemoryRateLimiterRegistry(Map.of(
                "two", new FixedWindowRateLimiter(2, Duration.ofMinutes(1), Duration.ofMinutes(2), ticker),
                "ten", new FixedWindowRateLimiter(10, Duration.ofMinutes(1), Duration.ofMinutes(2), ticker)));
        RateLimitInterceptor withBoth = new RateLimitInterceptor(registry, new DefaultKeyResolver(false));
        HandlerMethod overridden = new HandlerMethod(new ClassLevelController(),
                ClassLevelController.class.getDeclaredMethod("overridden"));

        withBoth.preHandle(request, response, overridden);

        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("10");
    }

    @Test
    void unknownLimiterNameFailsWithAClearMessageOnFirstUse() {
        assertThatThrownBy(() -> interceptor.preHandle(request, response, handler("typo")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No rate limiter named 'missing'")
                .hasMessageContaining("[two]");
    }

    @Test
    void retryAfterIsRoundedUpToWholeSecondsAndNeverZero() {
        assertThat(RateLimitInterceptor.secondsRoundedUp(Duration.ofMillis(1500))).isEqualTo(2);
        assertThat(RateLimitInterceptor.secondsRoundedUp(Duration.ofSeconds(3))).isEqualTo(3);
        assertThat(RateLimitInterceptor.secondsRoundedUp(Duration.ofNanos(1))).isEqualTo(1);
        assertThat(RateLimitInterceptor.secondsRoundedUp(Duration.ZERO)).isEqualTo(1);
    }

    @Test
    void responseBodyEscapesTheRequestPath() throws Exception {
        RateLimiterRegistry registry = new InMemoryRateLimiterRegistry(Map.of("two", new RateLimiter() {
            @Override
            public Decision tryAcquire(String key) {
                return Decision.reject(2, Duration.ofSeconds(1));
            }
        }));
        RateLimitInterceptor alwaysReject = new RateLimitInterceptor(registry, new DefaultKeyResolver(false));
        request.setRequestURI("/weird\"path\\");

        alwaysReject.preHandle(request, response, handler("limited"));

        assertThat(response.getContentAsString()).contains("\"instance\":\"/weird\\\"path\\\\\"");
    }

    private static HandlerMethod handler(String methodName) throws Exception {
        return new HandlerMethod(new SampleController(), SampleController.class.getDeclaredMethod(methodName));
    }

    static class SampleController {
        @RateLimit(name = "two")
        void limited() {
        }

        @RateLimit(name = "missing")
        void typo() {
        }

        void unlimited() {
        }
    }

    @RateLimit(name = "two")
    static class ClassLevelController {
        void one() {
        }

        @RateLimit(name = "ten")
        void overridden() {
        }
    }
}
