package com.handigital.talenthiring.apigateway.discovery;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * One allowlisted upstream address: a DNS host name or dotted IPv4 address and
 * a port, nothing else. No scheme, user info, path, IPv6 literal, percent
 * escape or whitespace is accepted, so a value that parses can be put into a
 * URL as it is. Host names compare case-insensitively (DNS does) and are kept
 * in lower case.
 */
public record HostPort(String host, int port) {

    /** RFC 1123 labels: letters, digits and inner hyphens, 1-63 characters each. */
    private static final Pattern HOST = Pattern.compile(
            "(?=.{1,253}$)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*");
    private static final Pattern PORT = Pattern.compile("[1-9][0-9]{0,4}");

    /** Parses {@code host:port}; empty for anything else. Never throws. */
    public static Optional<HostPort> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        int colon = value.lastIndexOf(':');
        if (colon <= 0 || colon != value.indexOf(':')) {
            return Optional.empty();
        }
        return of(value.substring(0, colon), value.substring(colon + 1));
    }

    /** A host and a port given separately (as a registry entry has them); empty unless both are valid. */
    public static Optional<HostPort> of(String host, String port) {
        if (host == null || port == null || !PORT.matcher(port).matches()) {
            return Optional.empty();
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if (!HOST.matcher(normalized).matches()) {
            return Optional.empty();
        }
        int number = Integer.parseInt(port);
        return number <= 65535 ? Optional.of(new HostPort(normalized, number)) : Optional.empty();
    }

    @Override
    public String toString() {
        return host + ":" + port;
    }
}
