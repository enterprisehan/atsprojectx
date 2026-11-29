package com.handigital.talenthiring.offerservice.service;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Last check before a notification payload is stored: it must carry no link
 * material at all — no URL, no compact JWT, no token/JTI parameter, no bearer
 * value, and not the reserved public-token JTI. The payload is built from an
 * allowlist of fields, so this only fires if data itself carries such text;
 * the database has the same rule as a CHECK constraint.
 */
public final class OfferNotificationPayloadGuard {

    private static final Pattern COMPACT_JWT = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.");
    private static final Pattern TOKEN_PARAMETER = Pattern.compile("[?&](token|access_token|jwt|jti)=", Pattern.CASE_INSENSITIVE);

    private OfferNotificationPayloadGuard() {
    }

    /** The reason the payload is unacceptable, or null when it is clean. Never echoes content. */
    public static String violation(String payload, String reservedJti) {
        if (payload.contains("://")) {
            return "contains a URL";
        }
        if (COMPACT_JWT.matcher(payload).find()) {
            return "contains a token";
        }
        if (TOKEN_PARAMETER.matcher(payload).find()) {
            return "contains a token parameter";
        }
        if (payload.toLowerCase(Locale.ROOT).contains("bearer ")) {
            return "contains a bearer value";
        }
        if (reservedJti != null && payload.contains(reservedJti)) {
            return "contains the public-token JTI";
        }
        return null;
    }
}
