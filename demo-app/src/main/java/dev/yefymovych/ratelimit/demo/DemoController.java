package dev.yefymovych.ratelimit.demo;

import dev.yefymovych.ratelimit.starter.KeyType;
import dev.yefymovych.ratelimit.starter.RateLimit;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Four endpoints that show the different limiters. The limits themselves are in application.yml. */
@RestController
@RequestMapping("/api")
public class DemoController {

    /** Fixed window, counted per client IP. */
    @GetMapping("/ping")
    @RateLimit(name = "ping")
    public Map<String, String> ping() {
        return Map.of("message", "pong");
    }

    /** Token bucket, counted per API key (header X-Api-Key). Requests without the header share one key. */
    @GetMapping("/search")
    @RateLimit(name = "search", key = KeyType.HEADER, header = "X-Api-Key")
    public Map<String, Object> search(@RequestParam(defaultValue = "") String q) {
        return Map.of("query", q, "results", List.of());
    }

    /** Sliding window, counted per client IP. */
    @GetMapping("/reports")
    @RateLimit(name = "reports")
    public Map<String, Object> reports() {
        return Map.of("generatedAt", Instant.now().toString(), "rows", 0);
    }

    /** No annotation, so no limit. */
    @GetMapping("/time")
    public Map<String, String> time() {
        return Map.of("now", Instant.now().toString());
    }
}
