package dev.yefymovych.ratelimit.demo;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.yefymovych.ratelimit.core.FakeTicker;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * End-to-end tests of the demo through MockMvc, with the real starter auto-configuration and a fake
 * clock. All tests share one application context (and so one set of limiters), therefore each test
 * uses its own IP address or API key.
 */
@SpringBootTest
@AutoConfigureMockMvc
class DemoApplicationTest {

    @TestConfiguration
    static class FakeClockConfig {
        /** The starter's own clock bean backs off because a Ticker bean already exists. */
        @Bean
        FakeTicker fakeTicker() {
            return new FakeTicker();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private FakeTicker ticker;

    @Test
    void pingAllowsFiveRequestsThenAnswers429() throws Exception {
        for (int i = 1; i <= 5; i++) {
            mockMvc.perform(get("/api/ping").with(clientIp("10.1.0.1")))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-RateLimit-Limit", "5"))
                    .andExpect(header().string("X-RateLimit-Remaining", String.valueOf(5 - i)));
        }

        mockMvc.perform(get("/api/ping").with(clientIp("10.1.0.1")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "10"))
                .andExpect(header().string("X-RateLimit-Limit", "5"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.title").value("Too Many Requests"))
                .andExpect(jsonPath("$.detail").value("Rate limit 'ping' exceeded. Retry after 10 seconds."))
                .andExpect(jsonPath("$.instance").value("/api/ping"))
                .andExpect(jsonPath("$.retryAfterSeconds").value(10));
    }

    @Test
    void pingLimitsEachIpSeparately() throws Exception {
        for (int i = 0; i < 6; i++) {
            mockMvc.perform(get("/api/ping").with(clientIp("10.2.0.1")));
        }

        mockMvc.perform(get("/api/ping").with(clientIp("10.2.0.1"))).andExpect(status().isTooManyRequests());
        mockMvc.perform(get("/api/ping").with(clientIp("10.2.0.2"))).andExpect(status().isOk());
    }

    @Test
    void forwardedForHeaderIsIgnoredByDefault() throws Exception {
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(get("/api/ping").with(clientIp("10.3.0.1")).header("X-Forwarded-For", "fake-" + i))
                    .andExpect(status().isOk());
        }

        // Changing the forged header did not give the client a fresh quota.
        mockMvc.perform(get("/api/ping").with(clientIp("10.3.0.1")).header("X-Forwarded-For", "fake-new"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void searchAllowsABurstOfThreePerApiKeyThenRefills() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/search").param("q", "java").header("X-Api-Key", "key-refill"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-RateLimit-Limit", "3"));
        }
        mockMvc.perform(get("/api/search").header("X-Api-Key", "key-refill"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "2"));

        ticker.advance(Duration.ofSeconds(2)); // one token is earned every 2 seconds

        mockMvc.perform(get("/api/search").header("X-Api-Key", "key-refill")).andExpect(status().isOk());
        mockMvc.perform(get("/api/search").header("X-Api-Key", "key-refill")).andExpect(status().isTooManyRequests());
    }

    @Test
    void differentApiKeysAreLimitedIndependently() throws Exception {
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(get("/api/search").header("X-Api-Key", "key-alice"));
        }

        mockMvc.perform(get("/api/search").header("X-Api-Key", "key-alice")).andExpect(status().isTooManyRequests());
        mockMvc.perform(get("/api/search").header("X-Api-Key", "key-bob")).andExpect(status().isOk());
    }

    @Test
    void requestsWithoutAnApiKeyShareOneAnonymousBucket() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/api/search").with(clientIp("10.4.0.1"))).andExpect(status().isOk());
        }

        // A different IP does not help: without the header everyone is "anonymous".
        mockMvc.perform(get("/api/search").with(clientIp("10.4.0.2"))).andExpect(status().isTooManyRequests());
    }

    @Test
    void reportsUseASlidingWindowOfTenPerMinute() throws Exception {
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(get("/api/reports").with(clientIp("10.5.0.1"))).andExpect(status().isOk());
        }

        mockMvc.perform(get("/api/reports").with(clientIp("10.5.0.1")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("X-RateLimit-Limit", "10"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("'reports'")));
    }

    @Test
    void theUnannotatedEndpointIsNeverLimited() throws Exception {
        for (int i = 0; i < 50; i++) {
            mockMvc.perform(get("/api/time").with(clientIp("10.6.0.1")))
                    .andExpect(status().isOk())
                    .andExpect(header().doesNotExist("X-RateLimit-Limit"));
        }
    }

    @Test
    void actuatorHealthIsAvailableAndNotLimited() throws Exception {
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
        }
    }

    private static RequestPostProcessor clientIp(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }
}
