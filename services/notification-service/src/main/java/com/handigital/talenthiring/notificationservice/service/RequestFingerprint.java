package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest;
import com.handigital.talenthiring.notificationservice.validation.NotificationRequestValidator.ValidatedRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * SHA-256 (lowercase hex, 64 characters) over the canonical JSON of the
 * request's semantic content, so an idempotent repeat can be told from a
 * conflicting reuse of the same identity.
 *
 * tenantId is deliberately excluded (it is part of the identity and comes from
 * the token), as is anything credential-like: no header, no token. occurredAt
 * is fingerprinted as its UTC instant, so the same moment written with a
 * different offset is the same request.
 */
final class RequestFingerprint {

    private RequestFingerprint() {
    }

    static String of(String sourceService, NotificationIntakeRequest request, ValidatedRequest validated) {
        Map<String, Object> content = new HashMap<>();
        content.put("eventId", request.eventId().toString());
        content.put("sourceService", sourceService);
        content.put("notificationType", request.notificationType());
        content.put("templateVersion", request.templateVersion());
        content.put("recipientType", request.recipient().type().name());
        content.put("recipientId", request.recipient().id());
        content.put("recipientEmail", request.recipient().email());
        content.put("recipientName", request.recipient().name());
        content.put("variables", validated.variables());
        content.put("secureLinks", validated.secureLinks());
        content.put("correlationId", validated.correlationId());
        content.put("occurredAt", validated.occurredAt().toInstant().toString());
        return sha256Hex(CanonicalJson.write(content));
    }

    static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
