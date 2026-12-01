package dev.yefymovych.ratelimit.starter;

import jakarta.servlet.http.HttpServletRequest;

/** The default {@link KeyResolver}: client IP, header value or one global key. */
public class DefaultKeyResolver implements KeyResolver {

    /** The key used by {@link KeyType#HEADER} when the header is missing or blank. */
    public static final String ANONYMOUS_KEY = "anonymous";

    /** The key used by {@link KeyType#GLOBAL}. */
    public static final String GLOBAL_KEY = "global";

    static final String FORWARDED_FOR_HEADER = "X-Forwarded-For";

    private final boolean trustForwardedFor;

    public DefaultKeyResolver(boolean trustForwardedFor) {
        this.trustForwardedFor = trustForwardedFor;
    }

    @Override
    public String resolve(HttpServletRequest request, RateLimit rateLimit) {
        return switch (rateLimit.key()) {
            case IP -> clientIp(request);
            case HEADER -> headerValue(request, rateLimit.header());
            case GLOBAL -> GLOBAL_KEY;
        };
    }

    /**
     * Returns the client IP.
     *
     * <p>{@code X-Forwarded-For} is an ordinary request header, so <em>any client can send it</em>. If
     * the application trusted it blindly, an attacker could put a different fake address in every
     * request and never hit a limit, or put someone else's address there and get that person
     * blocked. That is why it is ignored unless {@code ratelimit.trust-forwarded-for=true}, which you
     * should set only when a reverse proxy that you control sits in front and sets the header.
     *
     * <p>When it is trusted we take the <em>last</em> address in the list. Each proxy appends the address
     * it received the request from, so the last entry was written by our own proxy and is reliable,
     * whereas the first entries may have been supplied by the client. (With more than one proxy in
     * the chain, the last entry is the previous proxy, not the client: that setup needs a custom
     * {@link KeyResolver}.)
     */
    private String clientIp(HttpServletRequest request) {
        if (trustForwardedFor) {
            String header = request.getHeader(FORWARDED_FOR_HEADER);
            if (header != null && !header.isBlank()) {
                String[] addresses = header.split(",");
                String last = addresses[addresses.length - 1].trim();
                if (!last.isEmpty()) {
                    return last;
                }
            }
        }
        return request.getRemoteAddr();
    }

    private String headerValue(HttpServletRequest request, String headerName) {
        String value = request.getHeader(headerName);
        return (value == null || value.isBlank()) ? ANONYMOUS_KEY : value.trim();
    }
}
