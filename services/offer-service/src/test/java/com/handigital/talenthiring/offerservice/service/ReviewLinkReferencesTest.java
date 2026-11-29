package com.handigital.talenthiring.offerservice.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The opaque review-link reference handed to Notification Service, and the
 * payload guard that keeps link material out of the notification outbox.
 */
class ReviewLinkReferencesTest {

    static final String JWT = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJvZmZlciJ9.c2lnbmF0dXJlLWZvci10ZXN0cw";

    // ============================================================= REFERENCES

    @Test
    void generatedReferences_areOpaqueRandomAndSatisfyNotificationsRule() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String reference = ReviewLinkReferences.newReference();
            assertTrue(ReviewLinkReferences.isValid(reference), reference);
            assertTrue(reference.matches("[A-Za-z0-9_-]{1,100}"), "Notification 10A alphabet");
            assertFalse(reference.startsWith("eyJ"), "Notification 10A token rule");
            assertTrue(seen.add(reference), "unique");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com", "http://example.com", "/offers/review?token=abc",
            "https://careers.example.test/offers/review?token=" + JWT,
            JWT, "eyJhbGciOiJIUzI1NiJ9",
            "Bearer abc.def.ghi", "bearer ofr-0123456789abcdef0123456789abcdef",
            "ofr-0123456789abcdef0123456789abcdef\r\n", "ofr-0123456789abcdef\n0123456789abcdef",
            "ofr-0123456789abcdef 0123456789abcdef", " ofr-0123456789abcdef0123456789abcdef",
            "ofr-0123456789abcdef0123456789abcdef?x=1", "ofr-0123456789abcdef0123456789abcdef#frag",
            "ofr-0123456789abcdef0123456789abcdef&jti=1", "ofr-0123456789ABCDEF0123456789ABCDEF",
            "ofr-0123", "", "offer-7f3c9a2b"
    })
    void anythingButTheGeneratedOpaqueShape_isRejected(String reference) {
        assertFalse(ReviewLinkReferences.isValid(reference), reference);
    }

    @Test
    void aJtiLikeIdentifier_isRejected() {
        // Public-token JTIs are UUIDs; a reference can never be one.
        assertFalse(ReviewLinkReferences.isValid(UUID.randomUUID().toString()));
        assertFalse(ReviewLinkReferences.isValid("ofr-" + UUID.randomUUID()));
        assertFalse(ReviewLinkReferences.isValid(null));
    }

    // ================================================================== GUARD

    @Test
    void cleanPayload_passesTheGuard() {
        assertNull(OfferNotificationPayloadGuard.violation(
                "{\"secureLinks\":{\"review\":{\"resolver\":\"offer-service\",\"linkRef\":\"ofr-0123\"}}}", "jti-1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"x\":\"https://example.com\"}", "{\"x\":\"http://example.com\"}",
            "{\"x\":\"/offers/review?token=abc\"}", "{\"x\":\"" + JWT + "\"}",
            "{\"x\":\"Bearer abc\"}", "{\"x\":\"see &jti=abc\"}", "{\"x\":\"?access_token=abc\"}"
    })
    void linkMaterialInAPayload_isCaught(String payload) {
        assertNotNull(OfferNotificationPayloadGuard.violation(payload, "jti-1"), payload);
    }

    @Test
    void theReservedJti_isCaught() {
        String jti = UUID.randomUUID().toString();
        assertEquals("contains the public-token JTI",
                OfferNotificationPayloadGuard.violation("{\"x\":\"" + jti + "\"}", jti));
    }
}
