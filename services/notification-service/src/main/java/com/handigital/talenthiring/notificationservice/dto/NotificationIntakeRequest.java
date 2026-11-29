package com.handigital.talenthiring.notificationservice.dto;

import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.Map;
import java.util.UUID;

/**
 * A producer's request for one notification (POST /internal/v1/notifications).
 *
 * There is deliberately no tenantId: the tenant comes only from the verified
 * service token, and unknown properties — tenantId included — are rejected
 * (spring.jackson.deserialization.fail-on-unknown-properties). eventId and
 * sourceService are bound to the token by NotificationIntakeService.
 *
 * Structural rules live here; the semantic ones (notification type registry,
 * variables, secure links, occurredAt) in NotificationRequestValidator.
 */
public record NotificationIntakeRequest(

        @NotNull(message = "eventId is required")
        UUID eventId,

        @NotBlank(message = "sourceService is required")
        @Size(max = 100, message = "sourceService must be at most 100 characters")
        String sourceService,

        @NotBlank(message = "notificationType is required")
        @Size(max = 100, message = "notificationType must be at most 100 characters")
        String notificationType,

        @Positive(message = "templateVersion must be greater than 0")
        Integer templateVersion,

        @NotNull(message = "recipient is required")
        @Valid
        Recipient recipient,

        /** Flat template variables; values are strings, numbers or booleans. */
        @NotNull(message = "variables is required")
        Map<String, Object> variables,

        /** Optional opaque link references, keyed by link name. */
        @Size(max = 10, message = "secureLinks may contain at most 10 links")
        Map<String, @NotNull(message = "a secure link must not be null") @Valid SecureLink> secureLinks,

        @Size(max = 100, message = "correlationId must be at most 100 characters")
        @Pattern(regexp = "(?s).*\\S.*", message = "correlationId must not be blank")
        String correlationId,

        /** ISO-8601 with an explicit offset, e.g. 2026-10-07T09:15:30+05:30; parsed by the validator. */
        @NotBlank(message = "occurredAt is required")
        @Size(max = 64, message = "occurredAt must be at most 64 characters")
        String occurredAt
) {

    public record Recipient(

            @NotNull(message = "recipient.type is required")
            RecipientType type,

            @NotBlank(message = "recipient.id is required")
            @Size(max = 100, message = "recipient.id must be at most 100 characters")
            @Pattern(regexp = "\\S(.*\\S)?", message = "recipient.id must not start or end with whitespace")
            String id,

            @NotBlank(message = "recipient.email is required")
            @Size(max = 320, message = "recipient.email must be at most 320 characters")
            @Email(message = "recipient.email must be a valid email address")
            String email,

            @Size(max = 255, message = "recipient.name must be at most 255 characters")
            @Pattern(regexp = "(?s).*\\S.*", message = "recipient.name must not be blank")
            String name
    ) {
    }

    /**
     * An opaque reference the resolver service turns into a real link at
     * delivery time. Only these two fields exist — a url, token, jti or secret
     * property is an unknown property and is rejected. linkRef's character set
     * cannot hold a URL (no ':' or '/') or a JWT (no '.').
     */
    public record SecureLink(

            @NotBlank(message = "secure link resolver is required")
            @Size(max = 100, message = "secure link resolver must be at most 100 characters")
            String resolver,

            @NotBlank(message = "secure link linkRef is required")
            @Pattern(regexp = "[A-Za-z0-9_-]{1,100}",
                    message = "secure link linkRef must be 1-100 characters of letters, digits, '-' or '_'")
            String linkRef
    ) {
    }
}
