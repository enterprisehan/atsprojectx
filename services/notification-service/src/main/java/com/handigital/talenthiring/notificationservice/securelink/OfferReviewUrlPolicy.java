package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException.Code;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The one approved shape of a resolved Offer review link — exactly what
 * offer-service's PublicOfferService builds:
 *
 *   https://{approved host}{path}?token={compact JWT}
 *
 * with path {@code /offers/review} by default. The signed token is allowed
 * here, and only here, because Offer Service owns and signs it and the link
 * exists only transiently. Everything else is refused: any other scheme
 * (http, javascript, data, file, ...), credentials in the authority, another
 * host or port, another path, a fragment, any query other than the single
 * token parameter, a token that is not a compact JWT, whitespace or control
 * characters, and any Authorization/Bearer material.
 *
 * An empty host allowlist refuses every URL (fail closed).
 */
public final class OfferReviewUrlPolicy implements ResolvedUrlPolicy {

    public static final String DEFAULT_PATH = "/offers/review";

    static final int MAX_LENGTH = 4096;
    private static final Pattern QUERY = Pattern.compile("token=[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    private static final Pattern HOST = Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*");
    private static final Pattern PATH = Pattern.compile("(/[A-Za-z0-9._~-]+)+");

    private final Set<String> allowedHosts;
    private final String path;

    public OfferReviewUrlPolicy(Set<String> allowedHosts, String path) {
        this.allowedHosts = allowedHosts == null ? Set.of() : allowedHosts.stream()
                .map(host -> host.trim().toLowerCase(Locale.ROOT))
                .filter(host -> !host.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        for (String host : this.allowedHosts) {
            if (!HOST.matcher(host).matches()) {
                throw new IllegalStateException("Offer review link allowed hosts must be plain host names");
            }
        }
        if (path == null || !PATH.matcher(path).matches()) {
            throw new IllegalStateException("Offer review link path must be an absolute path such as " + DEFAULT_PATH);
        }
        this.path = path;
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
        if (!"https".equals(uri.getScheme())) {
            throw rejected("scheme must be https");
        }
        if (uri.getRawUserInfo() != null) {
            throw rejected("credentials in authority");
        }
        String host = uri.getHost();
        if (host == null || !allowedHosts.contains(host.toLowerCase(Locale.ROOT))) {
            throw rejected("host is not approved");
        }
        if (uri.getPort() != -1 && uri.getPort() != 443) {
            throw rejected("port is not approved");
        }
        if (!path.equals(uri.getRawPath())) {
            throw rejected("path is not the review path");
        }
        if (uri.getRawFragment() != null) {
            throw rejected("fragment");
        }
        if (uri.getRawQuery() == null || !QUERY.matcher(uri.getRawQuery()).matches()) {
            throw rejected("query must be exactly the signed review token");
        }
    }

    private static SecureLinkException rejected(String reason) {
        return new SecureLinkException(Code.RESOLVED_URL_REJECTED,
                "resolved link is not an approved Offer review URL (" + reason + ")");
    }
}
