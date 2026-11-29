package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException.Code;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The one approved shape of a resolved candidate activation link — exactly
 * what auth-service's CandidateActivationLinkService builds:
 *
 *   https://{approved host}{path}?token={43 base64url characters}
 *
 * with path {@code /candidate/activate} by default (the existing frontend
 * activation route). The activation token is allowed here, and only here,
 * because Auth owns it and the link exists only for this one render.
 * Everything else is refused, as for Offer review links: another scheme, host
 * or port, credentials in the authority, another path, a fragment, any other
 * query, whitespace or control characters, and Authorization/Bearer material.
 *
 * An empty host allowlist refuses every URL (fail closed).
 *
 * Local development only, and only when explicitly enabled
 * (allowLocalHttp, NOTIFICATION_CANDIDATE_ACTIVATION_ALLOW_LOCAL_HTTP; default
 * false): {@code http://} is also accepted for a loopback host — localhost or
 * 127.0.0.1 — that is itself in the allowlist, on any port, e.g.
 * {@code http://localhost:5173/candidate/activate?token=...}. Every other rule
 * (path, query, token shape, no credentials or fragment) still applies, and any
 * non-loopback host stays https-only. Disabled, behaviour is exactly https-only.
 */
public final class CandidateActivationUrlPolicy implements ResolvedUrlPolicy {

    public static final String DEFAULT_PATH = "/candidate/activate";

    static final int MAX_LENGTH = 2048;
    private static final Pattern QUERY = Pattern.compile("token=[A-Za-z0-9_-]{43}");
    private static final Pattern HOST = Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*");
    private static final Pattern PATH = Pattern.compile("(/[A-Za-z0-9._~-]+)+");
    /** The only hosts plain http may ever be allowed for, and then only when listed and enabled. */
    static final Set<String> LOCAL_HTTP_HOSTS = Set.of("localhost", "127.0.0.1");

    private final Set<String> allowedHosts;
    private final String path;
    private final boolean allowLocalHttp;

    /** The standard policy: https only. */
    public CandidateActivationUrlPolicy(Set<String> allowedHosts, String path) {
        this(allowedHosts, path, false);
    }

    /** @param allowLocalHttp local development only: also accept http for a listed loopback host */
    public CandidateActivationUrlPolicy(Set<String> allowedHosts, String path, boolean allowLocalHttp) {
        this.allowedHosts = allowedHosts == null ? Set.of() : allowedHosts.stream()
                .map(host -> host.trim().toLowerCase(Locale.ROOT))
                .filter(host -> !host.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        for (String host : this.allowedHosts) {
            if (!HOST.matcher(host).matches()) {
                throw new IllegalStateException("Candidate activation link allowed hosts must be plain host names");
            }
        }
        if (path == null || !PATH.matcher(path).matches()) {
            throw new IllegalStateException("Candidate activation link path must be an absolute path such as " + DEFAULT_PATH);
        }
        this.path = path;
        this.allowLocalHttp = allowLocalHttp;
    }

    /** True when plain http is enabled AND at least one listed host is a loopback host. */
    public boolean allowsLocalHttp() {
        return allowLocalHttp && allowedHosts.stream().anyMatch(LOCAL_HTTP_HOSTS::contains);
    }

    @Override
    public void check(String url) {
        if (url == null || url.isEmpty() || url.length() > MAX_LENGTH) {
            throw rejected("length");
        }
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= 0x20 || c >= 0x7f) {
                throw rejected("whitespace or control character");
            }
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("bearer") || lower.contains("authorization")) {
            throw rejected("credential material");
        }

        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException exception) {
            throw rejected("not a URI");
        }
        boolean https = "https".equals(uri.getScheme());
        boolean http = "http".equals(uri.getScheme());
        if (!https && !(http && allowLocalHttp)) {
            throw rejected("scheme must be https");
        }
        if (uri.getRawUserInfo() != null) {
            throw rejected("credentials in authority");
        }
        String host = uri.getHost();
        if (host == null || !allowedHosts.contains(host.toLowerCase(Locale.ROOT))) {
            throw rejected("host is not approved");
        }
        if (http && !LOCAL_HTTP_HOSTS.contains(host.toLowerCase(Locale.ROOT))) {
            throw rejected("http is allowed only for a local development host");
        }
        if (https && uri.getPort() != -1 && uri.getPort() != 443) {
            throw rejected("port is not approved");
        }
        if (!path.equals(uri.getRawPath())) {
            throw rejected("path is not the activation path");
        }
        if (uri.getRawFragment() != null) {
            throw rejected("fragment");
        }
        if (uri.getRawQuery() == null || !QUERY.matcher(uri.getRawQuery()).matches()) {
            throw rejected("query must be exactly the activation token");
        }
    }

    private static SecureLinkException rejected(String reason) {
        return new SecureLinkException(Code.RESOLVED_URL_REJECTED,
                "resolved link is not an approved candidate activation URL (" + reason + ")");
    }
}
