package com.handigital.talenthiring.authservice.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The proxies whose {@code X-Forwarded-For} / {@code X-Real-IP} headers are
 * believed, and the one place that turns a request into its client IP (rate
 * limiting in {@link RateLimitFilter}, the session IP recorded at login and
 * refresh).
 *
 * <p>{@code auth.rate-limit.trusted-proxies} is a comma-separated list of IPv4
 * or IPv6 addresses and CIDR ranges, e.g. {@code 10.213.80.10} (the Compose
 * gateway's fixed address, an exact match as before) or {@code 10.244.0.0/16}
 * (a pod network, where the gateway's address is not fixed). A bare address is
 * a single-host range (/32 or /128).
 *
 * <p>The list is validated at startup and an invalid entry stops the service:
 * a typo must never silently trust nothing or everything. Rejected: anything
 * that is not an IP literal (no host names, so no DNS lookups), a prefix out of
 * range, a network address with bits set beyond its prefix (ambiguous, e.g.
 * {@code 10.213.80.10/24}), and a /0 range (trusting every peer would let any
 * caller choose its own address).
 *
 * <p>Forwarded headers count only when the direct socket peer is trusted, and
 * only when they hold a valid IP literal; otherwise the peer's own address is
 * the client IP. The first (left-most) {@code X-Forwarded-For} entry is used:
 * the API gateway replaces the header with the single address it saw.
 */
@Component
public class TrustedProxies {

    static final String X_FORWARDED_FOR = "X-Forwarded-For";
    static final String X_REAL_IP = "X-Real-IP";

    /** What {@link #resolveClientIp} returns when the request has no peer address. */
    static final String UNKNOWN = "unknown";

    private static final Pattern IPV4_LITERAL =
            Pattern.compile("(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}");
    /**
     * Hex groups, colons and an optional embedded IPv4 tail; no zone ID, no
     * brackets. Starts with a hex digit or ':', the only strings the JDK parses
     * as literals rather than looking up.
     */
    private static final Pattern IPV6_CHARACTERS = Pattern.compile("[0-9A-Fa-f:][0-9A-Fa-f:.]*");

    private final List<Range> ranges;

    public TrustedProxies(
            @Value("${auth.rate-limit.trusted-proxies:127.0.0.1,0:0:0:0:0:0:0:1}") String trustedProxies) {
        List<Range> parsed = new ArrayList<>();
        if (trustedProxies != null) {
            for (String entry : trustedProxies.split(",")) {
                String trimmed = entry.strip();
                if (!trimmed.isEmpty()) {
                    parsed.add(Range.parse(trimmed));
                }
            }
        }
        this.ranges = List.copyOf(parsed);
    }

    /** Whether {@code address} (an IP literal) lies in a trusted range. Anything else is untrusted. */
    public boolean isTrusted(String address) {
        Optional<InetAddress> parsed = parseLiteral(address);
        return parsed.isPresent() && ranges.stream().anyMatch(range -> range.contains(parsed.get()));
    }

    /**
     * The client IP of {@code request}: a forwarded address when the direct peer
     * is a trusted proxy and the header holds a valid IP literal, otherwise the
     * peer's own address.
     */
    public String resolveClientIp(HttpServletRequest request) {
        String peer = request.getRemoteAddr();
        if (isTrusted(peer)) {
            String forwarded = request.getHeader(X_FORWARDED_FOR);
            if (forwarded != null && !forwarded.isBlank()) {
                // indexOf, not split: split(",") of "," is an empty array.
                int comma = forwarded.indexOf(',');
                String first = (comma < 0 ? forwarded : forwarded.substring(0, comma)).strip();
                if (parseLiteral(first).isPresent()) {
                    return first;
                }
            } else {
                String realIp = request.getHeader(X_REAL_IP);
                if (realIp != null && parseLiteral(realIp.strip()).isPresent()) {
                    return realIp.strip();
                }
            }
        }
        return peer != null && !peer.isBlank() ? peer : UNKNOWN;
    }

    /**
     * Parses an IPv4 or IPv6 literal without ever resolving a host name. The
     * syntax is checked first, so {@link InetAddress#getByName} only ever sees
     * strings it parses as literals (one containing ':' is never looked up).
     * IPv4-mapped IPv6 addresses come back as IPv4.
     */
    static Optional<InetAddress> parseLiteral(String text) {
        if (text == null || text.isEmpty()) {
            return Optional.empty();
        }
        boolean literal = IPV4_LITERAL.matcher(text).matches()
                || (text.indexOf(':') >= 0 && IPV6_CHARACTERS.matcher(text).matches());
        if (!literal) {
            return Optional.empty();
        }
        try {
            return Optional.of(InetAddress.getByName(text));
        } catch (UnknownHostException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** An address with a prefix length; contains every address sharing those leading bits. */
    private record Range(byte[] network, int prefixLength) {

        static Range parse(String entry) {
            int slash = entry.indexOf('/');
            String addressText = slash < 0 ? entry : entry.substring(0, slash);
            InetAddress address = parseLiteral(addressText).orElseThrow(() -> invalid(entry,
                    "not an IPv4 or IPv6 address (host names are not accepted)"));
            int maxPrefix = address instanceof Inet4Address ? 32 : 128;
            int prefix = maxPrefix;
            if (slash >= 0) {
                String prefixText = entry.substring(slash + 1);
                if (!prefixText.matches("\\d{1,3}")) {
                    throw invalid(entry, "the prefix length must be a number");
                }
                prefix = Integer.parseInt(prefixText);
                if (prefix > maxPrefix) {
                    throw invalid(entry, "the prefix length must be at most " + maxPrefix);
                }
                if (prefix == 0) {
                    throw invalid(entry, "a /0 range would trust every peer");
                }
            }
            byte[] network = address.getAddress();
            if (!hostBitsClear(network, prefix)) {
                throw invalid(entry, "bits are set beyond the /" + prefix
                        + " prefix; use the network address of the range");
            }
            return new Range(network, prefix);
        }

        boolean contains(InetAddress address) {
            byte[] candidate = address.getAddress();
            if (candidate.length != network.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (candidate[i] != network[i]) {
                    return false;
                }
            }
            int remainingBits = prefixLength % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = (0xFF << (8 - remainingBits)) & 0xFF;
            return (candidate[fullBytes] & mask) == (network[fullBytes] & mask);
        }

        private static boolean hostBitsClear(byte[] network, int prefix) {
            for (int bit = prefix; bit < network.length * 8; bit++) {
                if ((network[bit / 8] & (0x80 >>> (bit % 8))) != 0) {
                    return false;
                }
            }
            return true;
        }

        private static IllegalArgumentException invalid(String entry, String reason) {
            return new IllegalArgumentException(
                    "Invalid auth.rate-limit.trusted-proxies entry '" + entry + "': " + reason);
        }
    }
}
