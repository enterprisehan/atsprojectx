package com.handigital.talenthiring.notificationservice.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The last guard before a delivery attempt's error text is stored. */
class SafeErrorTextTest {

    private static final String RAW_TOKEN = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
    private static final String TOKEN_HASH = "n4bQgYhMfWWaL-qgxVrQFaO_TxsrC4Is0V1sFbDwCgg";
    private static final String JWT = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJlLXZhbHVl";

    @Test
    void fixedSafeMessages_areKeptAsTheyAre() {
        for (String safe : List.of(
                "SMTP_TEMPORARY_FAILURE: the server asked to try again later",
                "Provider threw IllegalStateException",
                "LINK_NOT_RESOLVED: secure link 'activation' resolver auth-service failed (ResourceAccessException)",
                "TEMPLATE_NOT_FOUND: CANDIDATE_ACTIVATION v1 en")) {
            assertEquals(safe, SafeErrorText.sanitize(safe));
        }
        assertNull(SafeErrorText.sanitize(null));
    }

    @Test
    void secureLinksAndUrls_areRedacted() {
        String text = SafeErrorText.sanitize(
                "could not reach https://careers.example.test/candidate/activate?token=" + RAW_TOKEN + " now");
        assertEquals("could not reach [redacted] now", text);

        assertEquals("at [redacted]", SafeErrorText.sanitize("at http://127.0.0.1:8081/internal/v1/x"));
    }

    @Test
    void tokensHashesAndCredentials_areRedacted() {
        String text = SafeErrorText.sanitize("token=" + RAW_TOKEN + " hash " + TOKEN_HASH + " jwt " + JWT
                + " Authorization: Bearer " + JWT + " password=hunter2 secret: s3cr3t");

        for (String secret : List.of(RAW_TOKEN, TOKEN_HASH, JWT, "eyJ", "hunter2", "s3cr3t")) {
            assertFalse(text.contains(secret), "'" + secret + "' survived in: " + text);
        }
        assertTrue(text.contains("[redacted]"), text);
    }

    @Test
    void identifiers_areKept() {
        UUID id = UUID.randomUUID();
        assertEquals("notification " + id + " attempt 3", SafeErrorText.sanitize("notification " + id + " attempt 3"));
    }

    @Test
    void longText_isBounded() {
        assertEquals(SafeErrorText.MAX_LENGTH, SafeErrorText.sanitize("x ".repeat(600)).length());
    }
}
