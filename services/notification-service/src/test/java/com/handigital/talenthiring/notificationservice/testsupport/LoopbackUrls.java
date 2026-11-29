package com.handigital.talenthiring.notificationservice.testsupport;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * The one rule for URLs a test may point at its own in-process stub (a Eureka
 * registry stub or a downstream recorder): {@code http://127.0.0.1:<port>},
 * optionally with a path or query, and nothing else.
 *
 * <p>The URL is parsed, never prefix-matched: {@code http://127.0.0.1:x@example.com/}
 * starts with {@code http://127.0.0.1:} but its host is {@code example.com}. A URL
 * is accepted only if it parses, its scheme is {@code http} (schemes are
 * case-insensitive), its host is exactly {@code 127.0.0.1} (no name, no other
 * spelling of the address), it has no user-info, an explicit port in 1-65535 and
 * no fragment, and its authority is exactly {@code 127.0.0.1:<port>}.
 *
 * <p>Identical in every service that has test stubs; keep the copies in step.
 */
public final class LoopbackUrls {

    /** The only host a test stub may listen on. */
    public static final String LOOPBACK_HOST = "127.0.0.1";

    private LoopbackUrls() {
    }

    /** True only for {@code http://127.0.0.1:<port>[path][?query]}; never throws. */
    public static boolean isLoopbackStubUrl(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            return false;
        }
        int port = uri.getPort();
        return "http".equalsIgnoreCase(uri.getScheme())
                && uri.getRawUserInfo() == null
                && LOOPBACK_HOST.equals(uri.getHost())
                && port >= 1 && port <= 65535
                && (LOOPBACK_HOST + ":" + port).equals(uri.getRawAuthority())
                && uri.getRawFragment() == null;
    }

    /**
     * Fails unless {@code value} is a loopback stub URL. The message names the
     * property but never repeats the value, which could carry user-info.
     */
    public static void requireLoopbackStubUrl(String property, String value) {
        if (!isLoopbackStubUrl(value)) {
            throw new IllegalStateException("A test stub URL must be http://" + LOOPBACK_HOST
                    + ":<port> (optionally with a path or query; no user-info, no fragment), but "
                    + property + " is not; the value is not shown.");
        }
    }
}
