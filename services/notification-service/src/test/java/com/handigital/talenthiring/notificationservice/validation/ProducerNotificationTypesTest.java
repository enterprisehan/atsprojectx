package com.handigital.talenthiring.notificationservice.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProducerNotificationTypesTest {

    private final ProducerNotificationTypes registry = new ProducerNotificationTypes();

    @Test
    void productionTypes_areSupported() {
        assertEquals(Set.of("OFFER_REVIEW_LINK", "CANDIDATE_ACTIVATION"), ProducerNotificationTypes.SUPPORTED);
        assertTrue(registry.isSupported("OFFER_REVIEW_LINK"));
        assertTrue(registry.isSupported("CANDIDATE_ACTIVATION"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OFFER_CREATED", "OFFER_ACCEPTED", "OFFER_DECLINED", "OFFER_WITHDRAWN",
            "INTERVIEW_SCHEDULED", "INTERVIEW_CANCELLED", "AUTH_ACCOUNT_VERIFICATION",
            "INTAKE_TEST", "JD_CONFIRMATION", "offer_review_link", "candidate_activation", "CANDIDATE_ACTIVATION_LINK", ""})
    void noOtherTypeIsSupported(String type) {
        assertFalse(registry.isSupported(type));
    }
}
