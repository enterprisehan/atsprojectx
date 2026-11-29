package com.handigital.talenthiring.auditservice.security;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SanitizationUtilsTest {

    @Test
    void redactsSensitiveKeysRecursively() {
        Map<String, Object> input = Map.of(
                "username", "john_doe",
                "password", "SecretPass123!",
                "apiKey", "key_abc123",
                "nested", Map.of(
                        "refreshToken", "token_xyz",
                        "status", "ACTIVE"
                ),
                "list", List.of(
                        Map.of("user_secret", "topsecret", "note", "public note")
                )
        );

        Map<String, Object> sanitized = SanitizationUtils.redactMap(input);

        assertEquals("john_doe", sanitized.get("username"));
        assertEquals("[REDACTED]", sanitized.get("password"));
        assertEquals("[REDACTED]", sanitized.get("apiKey"));

        @SuppressWarnings("unchecked")
        Map<String, Object> nested = (Map<String, Object>) sanitized.get("nested");
        assertEquals("[REDACTED]", nested.get("refreshToken"));
        assertEquals("ACTIVE", nested.get("status"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> list = (List<Map<String, Object>>) sanitized.get("list");
        assertEquals("[REDACTED]", list.get(0).get("user_secret"));
        assertEquals("public note", list.get(0).get("note"));
    }

    @Test
    void redactsJwtLikeStringsInValues() {
        String fakeJwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abc123sig";
        Map<String, Object> input = Map.of("headerVal", fakeJwt);

        Map<String, Object> sanitized = SanitizationUtils.redactMap(input);
        assertEquals("[REDACTED_TOKEN]", sanitized.get("headerVal"));
    }

    @Test
    void sanitizesTextAndStripsControlCharacters() {
        String inputWithCrlf = "First Line\r\nSecond Line\tWith Tabs\u0000";
        String cleaned = SanitizationUtils.sanitizeText(inputWithCrlf, 100);

        assertFalse(cleaned.contains("\r"));
        assertFalse(cleaned.contains("\n"));
        assertFalse(cleaned.contains("\t"));
        assertEquals("First Line  Second Line With Tabs", cleaned);
    }

    @Test
    void clipsTextBeyondMaxLength() {
        String longText = "A".repeat(300);
        String clipped = SanitizationUtils.sanitizeText(longText, 50);

        assertEquals(50, clipped.length());
    }
}
