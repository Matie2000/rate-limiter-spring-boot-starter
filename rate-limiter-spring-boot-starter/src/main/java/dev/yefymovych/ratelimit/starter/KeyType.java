package dev.yefymovych.ratelimit.starter;

/** What a {@link RateLimit} counts requests per. */
public enum KeyType {

    /** One counter per client IP address (see {@code ratelimit.trust-forwarded-for}). */
    IP,

    /**
     * One counter per value of a request header, named by {@link RateLimit#header()}. A request
     * without that header (or with a blank one) is counted under the shared key
     * {@value DefaultKeyResolver#ANONYMOUS_KEY}, so leaving the header out never escapes the limit.
     */
    HEADER,

    /** One counter shared by all callers. */
    GLOBAL
}
