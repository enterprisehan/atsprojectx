package com.handigital.talenthiring.notificationservice.controller;

import com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.security.KeyPair;
import java.util.Map;
import java.util.UUID;

import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contract test for the Offer Service producer (Steps 10B/10C): the exact
 * body Offer's relay sends — offer_notification_outbox.payload as Postgres
 * jsonb returns it (keys reordered, no templateVersion, fractional-second
 * occurredAt, correlationId = offer ID) — is accepted by the real, unchanged
 * intake with the production type registry; the relay's retry is an
 * idempotent replay; and only the opaque link reference is stored.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OfferProducerContractIntegrationTest {

    private static final KeyPair OFFER_SERVICE_KEYS = rsa(2048);
    private static final String LINK_REF = "ofr-0123456789abcdef0123456789abcdef";

    @DynamicPropertySource
    static void offerServicePublicKey(DynamicPropertyRegistry registry) {
        registry.add("offer-service.jwt.public-key", () -> ServiceTokens.publicKeyPem(OFFER_SERVICE_KEYS));
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final UUID eventId = UUID.randomUUID();
    private final UUID offerId = UUID.randomUUID();

    @BeforeEach
    void emptyTables() {
        jdbcTemplate.update("delete from delivery_attempts");
        jdbcTemplate.update("delete from notifications");
    }

    @Test
    void offersStoredPayload_isAccepted_thenReplayedIdempotently_storingOnlyTheOpaqueReference() throws Exception {
        String body = """
                {"eventId": "%s", "recipient": {"id": "501", "name": "Asha Candidate", "type": "CANDIDATE", \
                "email": "asha.candidate@example.com"}, "variables": {"jobTitle": "Backend Engineer", \
                "candidateName": "Asha Candidate", "offerExpiresAt": "20 October 2030, 6:30 PM IST"}, \
                "occurredAt": "2026-10-07T09:15:30.123456+05:30", "secureLinks": {"review": {"linkRef": "%s", \
                "resolver": "offer-service"}}, "correlationId": "%s", "sourceService": "offer-service", \
                "notificationType": "OFFER_REVIEW_LINK"}""".formatted(eventId, LINK_REF, offerId);

        relay(body).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("ACCEPTED"));
        relay(body).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ALREADY_ACCEPTED"));

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                select tenant_id, source_service, source_event_id, notification_type, template_version,
                       correlation_id, secure_links::text as links, row_to_json(n)::text as everything
                from notifications n""");
        assertEquals("tenant-a", row.get("tenant_id"), "tenant from the token");
        assertEquals("offer-service", row.get("source_service"));
        assertEquals(eventId, row.get("source_event_id"));
        assertEquals("OFFER_REVIEW_LINK", row.get("notification_type"));
        assertEquals(null, row.get("template_version"), "Offer leaves the version to Notification's default");
        assertEquals(offerId.toString(), row.get("correlation_id"));
        assertEquals("{\"review\": {\"linkRef\": \"" + LINK_REF + "\", \"resolver\": \"offer-service\"}}", row.get("links"));
        String everything = (String) row.get("everything");
        assertFalse(everything.contains("://"));
        assertFalse(everything.contains("eyJ"));
        assertFalse(everything.contains("token="));
        assertEquals(1, jdbcTemplate.queryForObject("select count(*) from notifications", Integer.class));
    }

    private ResultActions relay(String body) throws Exception {
        return mockMvc.perform(post("/internal/v1/notifications")
                .header("Authorization", "Bearer " + sign(validClaims(eventId), OFFER_SERVICE_KEYS.getPrivate()))
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(body));
    }
}
