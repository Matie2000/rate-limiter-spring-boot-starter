package dev.yefymovych.ratelimit.starter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class DefaultKeyResolverTest {

    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @Test
    void ipKeyIsTheSocketAddress() {
        request.setRemoteAddr("203.0.113.7");

        assertThat(new DefaultKeyResolver(false).resolve(request, annotation("ip"))).isEqualTo("203.0.113.7");
    }

    @Test
    void forwardedForIsIgnoredUnlessTrusted() {
        request.setRemoteAddr("203.0.113.7");
        request.addHeader("X-Forwarded-For", "198.51.100.99");

        assertThat(new DefaultKeyResolver(false).resolve(request, annotation("ip"))).isEqualTo("203.0.113.7");
    }

    @Test
    void trustedForwardedForUsesTheLastAddressWrittenByOurProxy() {
        request.setRemoteAddr("10.0.0.1");
        // The client forged the first entry; the proxy appended the real address it saw.
        request.addHeader("X-Forwarded-For", "1.2.3.4, 198.51.100.20");

        assertThat(new DefaultKeyResolver(true).resolve(request, annotation("ip"))).isEqualTo("198.51.100.20");
    }

    @Test
    void trustedButMissingOrBlankForwardedForFallsBackToTheSocketAddress() {
        request.setRemoteAddr("10.0.0.1");
        DefaultKeyResolver resolver = new DefaultKeyResolver(true);

        assertThat(resolver.resolve(request, annotation("ip"))).isEqualTo("10.0.0.1");

        request.addHeader("X-Forwarded-For", "  ");
        assertThat(resolver.resolve(request, annotation("ip"))).isEqualTo("10.0.0.1");
    }

    @Test
    void headerKeyIsTheHeaderValue() {
        request.addHeader("X-Api-Key", " key-123 ");

        assertThat(new DefaultKeyResolver(false).resolve(request, annotation("header"))).isEqualTo("key-123");
    }

    @Test
    void missingOrBlankHeaderIsLimitedUnderTheSharedAnonymousKey() {
        DefaultKeyResolver resolver = new DefaultKeyResolver(false);

        assertThat(resolver.resolve(request, annotation("header"))).isEqualTo("anonymous");

        request.addHeader("X-Api-Key", "");
        assertThat(resolver.resolve(request, annotation("header"))).isEqualTo("anonymous");
    }

    @Test
    void globalKeyIsTheSameForEveryone() {
        request.setRemoteAddr("203.0.113.7");
        MockHttpServletRequest other = new MockHttpServletRequest();
        other.setRemoteAddr("203.0.113.8");
        DefaultKeyResolver resolver = new DefaultKeyResolver(false);

        assertThat(resolver.resolve(request, annotation("global"))).isEqualTo(resolver.resolve(other, annotation("global")));
    }

    /** Reads real annotations from the sample methods below, so the tests do not need mocks. */
    private static RateLimit annotation(String method) {
        try {
            return Samples.class.getDeclaredMethod(method).getAnnotation(RateLimit.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    static class Samples {
        @RateLimit(name = "x", key = KeyType.IP)
        void ip() {
        }

        @RateLimit(name = "x", key = KeyType.HEADER, header = "X-Api-Key")
        void header() {
        }

        @RateLimit(name = "x", key = KeyType.GLOBAL)
        void global() {
        }
    }
}
