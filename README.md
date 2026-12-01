# rate-limiter-spring-boot-starter

A small rate-limiting library packaged as a Spring Boot starter. The core module implements three
classic algorithms (fixed window, sliding window counter, token bucket) in plain Java with no Spring
dependency and an injectable clock. The starter module adds auto-configuration, a `@RateLimit`
annotation for Spring MVC controllers, IP / header / global keys, and standard `429 Too Many Requests`
responses with `Retry-After` and `X-RateLimit-*` headers. A demo application shows it all working.
Built with Java 21, Spring Boot 4.2.0 and Gradle (Kotlin DSL).

## The three algorithms

| | Fixed window | Sliding window counter | Token bucket |
|---|---|---|---|
| **How it works** | Time is cut into equal windows; a counter per key is reset at each window start. | Keeps the current and the previous window's counter and estimates the last window as `previous * (1 - elapsedFraction) + current`. | Each key has a bucket of up to `capacity` tokens that refills at a constant rate; a request takes one token. |
| **Memory per key** | One counter + one window number | Two counters + one window number | One `double` + one timestamp |
| **Burst behaviour** | Up to **2x the limit** around a window boundary | At most about the limit; smooth, but the result is an approximation | Controlled bursts: up to `capacity` at once, then the refill rate |
| **When to use** | Simplicity matters more than precision (internal tools, coarse quotas) | You want "N per period" without the boundary spike | Real clients are bursty and you want to bound the average rate (public APIs) |
| **Class** | `FixedWindowRateLimiter` | `SlidingWindowRateLimiter` | `TokenBucketRateLimiter` |

### Why the fixed window has a boundary problem

Limit: 10 requests per 10 seconds. The client waits for the end of a window and sends 10 requests,
then sends 10 more right after the boundary:

```
 window 0 (0s - 10s)           window 1 (10s - 20s)
|-----------------------------|-----------------------------|
                         ##########|##########
                          10 here  | 10 here
                         <------ 20 requests in ~0.2 s ----->
```

Every window individually stayed within its limit, but the server saw 20 requests in a fraction of
a second. The sliding window counter still counts the old window with a weight of almost 1 right after
the boundary, so only about one more request fits. `BoundaryBurstTest` demonstrates both behaviours.

## Using the starter

### 1. Add the dependency

Using a Gradle composite build (the simplest while the library is not on a public repository). In the
settings file of your application:

```kotlin
includeBuild("../rate-limiter-spring-boot-starter")
```

and in its `build.gradle.kts`:

```kotlin
dependencies {
    implementation("dev.yefymovych:rate-limiter-spring-boot-starter")
}
```

Or publish to your local Maven repository and depend on the version:

```bash
./gradlew publishToMavenLocal
```

```kotlin
repositories { mavenLocal(); mavenCentral() }
dependencies {
    implementation("dev.yefymovych:rate-limiter-spring-boot-starter:0.1.0-SNAPSHOT")
}
```

The starter needs a servlet-based Spring MVC application (`spring-boot-starter-webmvc`).

### 2. Configure limiters

```yaml
ratelimit:
  enabled: true               # default true
  trust-forwarded-for: false  # default false, see "Design decisions"
  limiters:
    ping:
      algorithm: fixed-window   # fixed-window | sliding-window | token-bucket
      limit: 5
      window: 10s
    reports:
      algorithm: sliding-window
      limit: 10
      window: 1m
    search:
      algorithm: token-bucket
      capacity: 3               # largest burst
      refill-per-second: 0.5    # one token every 2 seconds
      # idle-timeout: 10m       # optional: how long an unused key is remembered
```

`fixed-window` and `sliding-window` need `limit` and `window`; `token-bucket` needs `capacity` and
`refill-per-second`. The configuration is validated at startup and all problems are reported together:

```
Invalid rate limiter configuration:
 - ratelimit.limiters.broken.limit must be at least 1 but was 0
 - ratelimit.limiters.broken.window is required
```

### 3. Annotate controllers

```java
@RestController
@RequestMapping("/api")
public class DemoController {

    @GetMapping("/ping")
    @RateLimit(name = "ping")                                   // per client IP (default)
    public Map<String, String> ping() { ... }

    @GetMapping("/search")
    @RateLimit(name = "search", key = KeyType.HEADER, header = "X-Api-Key")
    public Map<String, Object> search() { ... }                 // per API key

    @GetMapping("/stats")
    @RateLimit(name = "reports", key = KeyType.GLOBAL)          // one counter for everybody
    public Map<String, Object> stats() { ... }
}
```

`@RateLimit` can also be placed on a controller class; a method-level annotation overrides it.
Rules worth knowing:

- A `@RateLimit` that names a limiter missing from the configuration **fails the application at
  startup** with a message that lists the known limiters. (The alternative, failing on first use, would
  leave the endpoint silently unprotected until someone calls it.) `key = HEADER` without `header` also
  fails at startup.
- With `KeyType.HEADER`, a request **without** the header (or with a blank one) is counted under the
  shared key `anonymous`. Leaving the header out therefore cannot be used to escape the limit; all
  anonymous callers share one bucket.
- Every bean (`RateLimiterRegistry`, `KeyResolver`, the interceptor, the `Ticker` clock) is
  `@ConditionalOnMissingBean`: define your own bean of that type and it replaces the default.
- `ratelimit.enabled=false` switches the starter off completely. It is also inactive in
  non-web applications.

## What a 429 looks like

Captured from the running demo with `curl` (`/api/ping` allows 5 requests per 10 seconds per IP):

```
$ curl -i http://localhost:18080/api/ping        # 1st request
HTTP/1.1 200
X-RateLimit-Limit: 5
X-RateLimit-Remaining: 4
Content-Type: application/json

{"message":"pong"}

$ curl -i http://localhost:18080/api/ping        # 6th request within the window
HTTP/1.1 429
X-RateLimit-Limit: 5
X-RateLimit-Remaining: 0
Retry-After: 9
Content-Type: application/problem+json;charset=UTF-8

{"type":"about:blank","title":"Too Many Requests","status":429,"detail":"Rate limit 'ping' exceeded. Retry after 9 seconds.","instance":"/api/ping","retryAfterSeconds":9}
```

And the token bucket on `/api/search` (burst of 3, per `X-Api-Key`); the 4th request in a row:

```
$ curl -i -H "X-Api-Key: demo-key-1" "http://localhost:18080/api/search?q=java"
HTTP/1.1 429
X-RateLimit-Limit: 3
X-RateLimit-Remaining: 0
Retry-After: 2
Content-Type: application/problem+json;charset=UTF-8

{"type":"about:blank","title":"Too Many Requests","status":429,"detail":"Rate limit 'search' exceeded. Retry after 2 seconds.","instance":"/api/search","retryAfterSeconds":2}
```

A different key (`demo-key-2`) was still answered with `200` at that moment, and `/api/time`
(no annotation) always answers `200` without any `X-RateLimit-*` headers. `Retry-After` is in whole
seconds, rounded up.

To try it yourself (JDK 21):

```bash
./gradlew :demo-app:bootRun
curl -i http://localhost:8080/api/ping
```

## Module structure

```
rate-limiter-spring-boot-starter/
|-- gradle/libs.versions.toml            shared versions (Spring Boot) in one place
|-- build.gradle.kts, settings.gradle.kts
|-- rate-limiter-core/                   plain Java, no Spring
|   |-- src/main/.../core/               RateLimiter, Decision, Ticker, the 3 algorithms
|   |-- src/testFixtures/.../FakeTicker  fake clock shared with the other modules' tests
|   `-- src/test/                        algorithm, boundary, eviction and concurrency tests
|-- rate-limiter-spring-boot-starter/    auto-configuration on top of the core
|   |-- src/main/.../starter/            @RateLimit, properties, registry, key resolver, interceptor
|   `-- src/main/resources/META-INF/spring/...AutoConfiguration.imports
`-- demo-app/                            Spring Boot app with four endpoints and Actuator health
```

## Running the tests

```bash
./gradlew build           # compile + all tests of all modules
./gradlew test            # tests only
./gradlew :rate-limiter-core:test
```

Tests never sleep: they move a `FakeTicker` by hand. The single exception is `RealClockSmokeTest`
in the core module (tagged `real-clock`), which sleeps for a quarter of a second to check the default
system clock wiring. The concurrency tests freeze the clock, start 32 threads at once with a latch and
assert that exactly `limit` requests are allowed.

## Design decisions

**A separate core module without Spring.** The algorithms do not need a framework, and keeping them
free of it makes them easy to test (plain unit tests, no application context), easy to read, and
reusable from, say, a Netty server or a CLI. The starter is a thin adapter on top. The dependency points
one way only: starter -> core.

**An injectable time source (`Ticker`).** Rate limiting is all about time, and tests that call
`Thread.sleep` are slow and flaky. With a `Ticker` interface the tests advance a fake clock instantly and
check exact values such as "6 seconds until the window ends". It uses `nanoTime` (monotonic) rather than
wall-clock time, so clock adjustments (NTP, daylight saving) cannot reset or extend a window.

**Per-key atomic updates with `ConcurrentHashMap.compute`.** "Read the counter, compare with the limit,
increment" must be one indivisible step, otherwise two threads can both see 99 of 100 and both pass.
`compute` runs its function atomically for one key and does not block other keys, which is simpler to
reason about than `AtomicInteger` plus a compare-and-set loop for resetting windows. The state objects
are plain mutable classes that are only touched inside `compute`.

**Eviction without a background thread.** Idle keys are removed by a sweep that runs at most once per
`idle-timeout`, triggered by normal requests. No thread to start, stop or leak. The sweep removes entries
with `computeIfPresent`, so it cannot delete a state that a request is updating at that moment. The
constructors reject an idle timeout that is shorter than the algorithm needs (for example shorter than a
window), because forgetting a key early would give a client a free quota.

**`X-Forwarded-For` is opt-in.** The header is just a request header: any client can send
`X-Forwarded-For: 1.2.3.4` and, if the server trusted it, pick a fresh "IP" with every request and never
be limited, or frame someone else's address. It is only meaningful behind a reverse proxy you control,
so `ratelimit.trust-forwarded-for` defaults to `false`. When enabled, the starter uses the **last**
address in the header, the one appended by your own proxy; earlier entries may have been supplied by the
client. (Setups with several chained proxies need a custom `KeyResolver` bean.)

**Interceptor, not filter.** A `HandlerInterceptor` runs after Spring MVC picked the controller method, so
the annotation can be read from it, and unannotated endpoints cost nothing.

**Hand-written problem-detail JSON.** The 429 body follows RFC 9457 but is assembled by hand (with proper
escaping) so that the starter does not depend on one specific JSON library.

**Hand-written configuration validation.** The rules depend on the algorithm, so a small `validate()`
method with precise messages is clearer than annotations, and it needs no extra dependency.

**In-memory only.** State lives in the JVM's heap. That keeps the library dependency-free and fast
(a map lookup), and is the right scope for a single instance or for a limit that is per instance anyway.
A **distributed version** (several application instances sharing one limit) would need:

- a shared store such as Redis, with the check-and-update done **atomically on the server**, typically
  a Lua script (or `INCR` plus `EXPIRE` for a fixed window), because a read-then-write from the
  application would race between instances;
- one clock for everybody: use the store's time, or accept small skews, since the instances' own
  `nanoTime` values are unrelated;
- keys with a TTL so that Redis expires idle clients itself (replacing the in-process sweep);
- a decision about failure: if Redis is unreachable, "fail open" (allow) or "fail closed" (reject).

The `RateLimiter` interface would stay the same; only a new implementation and a registry bean would be
added, which the `@ConditionalOnMissingBean` setup already allows.

## Limitations and possible next steps

- State is per JVM and lost on restart; limits are not shared between instances (see above).
- The sliding window counter is an approximation, and its `Retry-After` is computed assuming no other
  requests arrive in the meantime.
- Servlet (Spring MVC) only; no WebFlux support, no plain servlet filter for non-annotated routes.
- Keys come from untrusted input (an `X-Api-Key` header can be any string), so an attacker can create many
  keys. Idle eviction bounds memory over time, but there is no hard cap on the number of keys.
- With `trust-forwarded-for` and several proxies a custom `KeyResolver` is required.
- No metrics (for example Micrometer counters of allowed and rejected requests).
- No per-limiter response customisation (custom body or status) and no `@RateLimit` support for
  non-controller beans.
- Possible next steps: a Redis-backed `RateLimiterRegistry`, Micrometer metrics, a WebFlux variant,
  a cap on tracked keys, publishing to Maven Central.

## About

Built by Yaroslav Yefymovych as a learning project.
