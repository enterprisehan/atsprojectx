package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest;
import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest.Recipient;
import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest.SecureLink;
import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import com.handigital.talenthiring.notificationservice.validation.NotificationRequestValidator;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestFingerprintTest {

    private static final UUID EVENT = UUID.fromString("6f1c2a52-1d7e-4c4f-9d60-0b0f6a1f3c11");
    private final NotificationRequestValidator validator = new NotificationRequestValidator("INTAKE_TEST"::equals);

    @Test
    void isLowercaseSha256Hex() {
        assertTrue(fingerprint(base()).matches("[0-9a-f]{64}"));
    }

    @Test
    void isDeterministic_regardlessOfKeyOrderOrNumberFormOrOffset() {
        Map<String, Object> reordered = new LinkedHashMap<>();
        reordered.put("urgent", true);
        reordered.put("attempt", 2.0);
        reordered.put("name", "Asha");

        NotificationIntakeRequest same = with(base(), r -> copy(r, reordered, "2026-10-07T03:45:30Z", r.correlationId()));

        assertEquals(fingerprint(base()), fingerprint(same));
    }

    @Test
    void correlationIdIsFingerprintedTrimmed() {
        assertEquals(fingerprint(base()), fingerprint(with(base(), r -> copy(r, r.variables(), r.occurredAt(), "  corr-1 "))));
    }

    @Test
    void everySemanticFieldChangesTheFingerprint() {
        String original = fingerprint(base());
        Recipient recipient = base().recipient();

        assertNotEquals(original, fingerprint(new NotificationIntakeRequest(UUID.randomUUID(), "offer-service",
                "INTAKE_TEST", 1, recipient, base().variables(), base().secureLinks(), "corr-1", base().occurredAt())));
        assertNotEquals(original, fingerprint(withTemplateVersion(2)));
        assertNotEquals(original, fingerprint(withTemplateVersion(null)));
        assertNotEquals(original, fingerprint(withRecipient(new Recipient(RecipientType.USER, "501", "a@example.com", "Asha"))));
        assertNotEquals(original, fingerprint(withRecipient(new Recipient(RecipientType.CANDIDATE, "502", "a@example.com", "Asha"))));
        assertNotEquals(original, fingerprint(withRecipient(new Recipient(RecipientType.CANDIDATE, "501", "b@example.com", "Asha"))));
        assertNotEquals(original, fingerprint(withRecipient(new Recipient(RecipientType.CANDIDATE, "501", "a@example.com", null))));
        assertNotEquals(original, fingerprint(with(base(), r -> copy(r, Map.of("name", "Other"), r.occurredAt(), r.correlationId()))));
        assertNotEquals(original, fingerprint(with(base(), r -> copy(r, r.variables(), "2026-10-07T09:15:31+05:30", r.correlationId()))));
        assertNotEquals(original, fingerprint(with(base(), r -> copy(r, r.variables(), r.occurredAt(), "corr-2"))));
        assertNotEquals(original, fingerprint(with(base(), r -> copy(r, r.variables(), r.occurredAt(), null))));
        assertNotEquals(original, fingerprint(new NotificationIntakeRequest(EVENT, "offer-service", "INTAKE_TEST", 1,
                recipient, base().variables(), Map.of("review", new SecureLink("offer-service", "other-ref")),
                "corr-1", base().occurredAt())));
        assertNotEquals(original, fingerprint(new NotificationIntakeRequest(EVENT, "offer-service", "INTAKE_TEST", 1,
                recipient, base().variables(), null, "corr-1", base().occurredAt())));
    }

    // ================================================================ helpers

    private static NotificationIntakeRequest base() {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("name", "Asha");
        variables.put("attempt", 2);
        variables.put("urgent", true);
        return new NotificationIntakeRequest(EVENT, "offer-service", "INTAKE_TEST", 1,
                new Recipient(RecipientType.CANDIDATE, "501", "a@example.com", "Asha"),
                variables, Map.of("review", new SecureLink("offer-service", "ref-1")),
                "corr-1", "2026-10-07T09:15:30+05:30");
    }

    private String fingerprint(NotificationIntakeRequest request) {
        return RequestFingerprint.of("offer-service", request, validator.validate(request, "offer-service"));
    }

    private static NotificationIntakeRequest with(NotificationIntakeRequest request,
                                                  UnaryOperator<NotificationIntakeRequest> change) {
        return change.apply(request);
    }

    private static NotificationIntakeRequest copy(NotificationIntakeRequest r, Map<String, Object> variables,
                                                  String occurredAt, String correlationId) {
        return new NotificationIntakeRequest(r.eventId(), r.sourceService(), r.notificationType(), r.templateVersion(),
                r.recipient(), variables, r.secureLinks(), correlationId, occurredAt);
    }

    private static NotificationIntakeRequest withTemplateVersion(Integer version) {
        NotificationIntakeRequest r = base();
        return new NotificationIntakeRequest(r.eventId(), r.sourceService(), r.notificationType(), version,
                r.recipient(), r.variables(), r.secureLinks(), r.correlationId(), r.occurredAt());
    }

    private static NotificationIntakeRequest withRecipient(Recipient recipient) {
        NotificationIntakeRequest r = base();
        return new NotificationIntakeRequest(r.eventId(), r.sourceService(), r.notificationType(), r.templateVersion(),
                recipient, r.variables(), r.secureLinks(), r.correlationId(), r.occurredAt());
    }
}
