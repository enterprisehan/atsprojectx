package com.handigital.talenthiring.notificationservice.provider;

import com.handigital.talenthiring.notificationservice.entity.RecipientType;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Everything a provider needs to deliver one notification, and nothing more:
 * no entity, tenant, service principal, token or secure-link reference.
 * Secure links are resolved to real links before a request is built (a later
 * phase).
 *
 * content is the already-rendered message — provider-neutral: an email uses
 * the subject and body, a channel without subjects would use the body alone.
 * It is null until the template phase renders it; a provider that needs
 * content refuses a request without it rather than inventing any.
 *
 * toString() is redacted — the email address, variable values and content
 * never reach a log line through an accidental string concatenation.
 */
public record DeliveryRequest(
        UUID notificationId,
        String notificationType,
        RecipientType recipientType,
        String recipientId,
        String recipientEmail,
        String recipientName,
        Integer templateVersion,
        Map<String, Object> variables,
        Content content
) {

    public DeliveryRequest {
        Objects.requireNonNull(notificationId, "notificationId");
        Objects.requireNonNull(notificationType, "notificationType");
        Objects.requireNonNull(recipientType, "recipientType");
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(recipientEmail, "recipientEmail");
        variables = variables == null ? Map.of() : Map.copyOf(variables);
    }

    /**
     * Rendered message content: a plain-text body and an optional subject.
     * The subject may not contain line breaks, so it can never smuggle extra
     * headers into an email.
     */
    public record Content(String subject, String textBody) {

        public Content {
            if (textBody == null || textBody.isBlank()) {
                throw new IllegalArgumentException("textBody must not be blank");
            }
            if (subject != null && (subject.indexOf('\r') >= 0 || subject.indexOf('\n') >= 0)) {
                throw new IllegalArgumentException("subject must not contain line breaks");
            }
        }

        @Override
        public String toString() {
            return "Content[redacted]";
        }
    }

    @Override
    public String toString() {
        return "DeliveryRequest[notificationId=" + notificationId
                + ", notificationType=" + notificationType
                + ", recipientType=" + recipientType
                + ", recipientId=" + recipientId
                + ", templateVersion=" + templateVersion
                + ", variables=" + variables.size() + " redacted"
                + ", content=" + (content == null ? "none" : "redacted") + "]";
    }
}
