package com.handigital.talenthiring.offerservice.service;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Opaque review-link references: what Notification Service stores as
 * secureLinks.review.linkRef.
 *
 * A reference is "ofr-" + 32 random hex digits (128 bits): unguessable,
 * meaningless outside Offer Service, and free of the JTI, the token, the
 * tenant, the candidate and the offer. Its alphabet cannot hold a URL,
 * query, fragment, whitespace, line break or JWT, and it can never start
 * with "eyJ" — so it always satisfies Notification Service's opaque-reference
 * rule ([A-Za-z0-9_-]{1,100}, not "eyJ…").
 */
final class ReviewLinkReferences {

    /** The exact generated shape (also enforced by a CHECK constraint). */
    static final Pattern GENERATED = Pattern.compile("ofr-[0-9a-f]{32}");

    /** Notification Service's Step 10A rule for any opaque reference. */
    static final Pattern NOTIFICATION_OPAQUE_RULE = Pattern.compile("[A-Za-z0-9_-]{1,100}");

    private static final SecureRandom RANDOM = new SecureRandom();

    private ReviewLinkReferences() {
    }

    static String newReference() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return "ofr-" + HexFormat.of().formatHex(bytes);
    }

    /** True only for a reference this service generated that Notification will also accept. */
    static boolean isValid(String reference) {
        return reference != null
                && GENERATED.matcher(reference).matches()
                && NOTIFICATION_OPAQUE_RULE.matcher(reference).matches()
                && !reference.startsWith("eyJ");
    }
}
