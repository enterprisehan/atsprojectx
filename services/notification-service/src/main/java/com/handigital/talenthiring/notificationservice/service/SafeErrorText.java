package com.handigital.talenthiring.notificationservice.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The last guard before a delivery attempt's error message is stored. Every
 * producer of that text already builds it from fixed, safe parts; this strips
 * anything link- or credential-shaped that might still slip through (a
 * provider or library message, a future code path), so a secure link, a raw
 * activation token, a JWT, a token hash or an Authorization value never
 * reaches the database across any number of retries.
 *
 * Redacts: URLs (any scheme://...), compact JWTs, Bearer/Basic values,
 * Authorization headers, token/secret/password-like key=value pairs, and long
 * opaque runs (32+ base64url/hex characters, e.g. a raw token or its hash).
 * Canonical UUIDs — the identifiers the dispatcher itself logs — are kept.
 */
public final class SafeErrorText {

    public static final int MAX_LENGTH = 500;
    static final String REDACTED = "[redacted]";

    private static final Pattern URL = Pattern.compile("(?i)\\b[a-z][a-z0-9+.-]*://\\S*");
    private static final Pattern JWT = Pattern.compile("eyJ[A-Za-z0-9_-]*(?:\\.[A-Za-z0-9_-]*){1,2}");
    private static final Pattern AUTH_SCHEME = Pattern.compile("(?i)\\b(bearer|basic)\\s+\\S+");
    private static final Pattern AUTH_HEADER = Pattern.compile("(?i)\\b(authorization|proxy-authorization)\\s*[:=]\\s*\\S+");
    private static final Pattern SECRET_PAIR = Pattern.compile(
            "(?i)\\b(token|access_token|refresh_token|id_token|jwt|jti|password|passwd|secret|api[_-]?key|signature|sig)"
                    + "\\s*[=:]\\s*[^\\s&,;]+");
    private static final Pattern OPAQUE = Pattern.compile("[A-Za-z0-9_-]{32,}");
    private static final Pattern UUID_SHAPE =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private SafeErrorText() {
    }

    /** {@code text} with sensitive material redacted and bounded to {@link #MAX_LENGTH}; null stays null. */
    public static String sanitize(String text) {
        if (text == null) {
            return null;
        }
        String safe = URL.matcher(text).replaceAll(REDACTED);
        safe = JWT.matcher(safe).replaceAll(REDACTED);
        safe = AUTH_HEADER.matcher(safe).replaceAll("$1: " + REDACTED);
        safe = AUTH_SCHEME.matcher(safe).replaceAll("$1 " + REDACTED);
        safe = SECRET_PAIR.matcher(safe).replaceAll("$1=" + REDACTED);
        safe = redactOpaqueRuns(safe);
        return safe.length() <= MAX_LENGTH ? safe : safe.substring(0, MAX_LENGTH);
    }

    private static String redactOpaqueRuns(String text) {
        Matcher matcher = OPAQUE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String run = matcher.group();
            matcher.appendReplacement(out, Matcher.quoteReplacement(isOnlyUuids(run) ? run : REDACTED));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** A run made solely of canonical UUIDs (joined by '-' at most), which are identifiers, not secrets. */
    private static boolean isOnlyUuids(String run) {
        return UUID_SHAPE.matcher(run).replaceAll("").replace("-", "").isEmpty();
    }
}
