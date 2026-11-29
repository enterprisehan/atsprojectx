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
import tools.jackson.databind.json.JsonMapper;

import java.security.KeyPair;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * OFFER_REVIEW_LINK through the unchanged Step 5 intake with the PRODUCTION
 * notification-type registry (no test registry imported). The review link can
 * reach Notification Service only as an opaque secure-link reference: as a
 * variable it is refused, and a link reference cannot hold a URL — so no raw
 * review URL or token is ever stored.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OfferReviewLinkIntakeIntegrationTest {

    private static final KeyPair OFFER_SERVICE_KEYS = rsa(2048);

    @DynamicPropertySource
    static void offerServicePublicKey(DynamicPropertyRegistry registry) {
        registry.add("offer-service.jwt.public-key", () -> ServiceTokens.publicKeyPem(OFFER_SERVICE_KEYS));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JsonMapper jsonMapper;

    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void emptyTables() {
        jdbcTemplate.update("delete from delivery_attempts");
        jdbcTemplate.update("delete from notifications");
    }

    @Test
    void offerReviewLink_isAccepted_withAnOpaqueReviewReference() throws Exception {
        intake(body()).andExpect(status().isAccepted());

        Map<String, Object> row = jdbcTemplate.queryForMap("select * from notifications");
        assertEquals("OFFER_REVIEW_LINK", row.get("notification_type"));
        assertEquals("QUEUED", row.get("status"));
        String stored = row.get("variables") + " " + row.get("secure_links");
        assertFalse(stored.contains("://"), stored);
        assertFalse(stored.contains("eyJ"), stored);
        assertFalse(stored.toLowerCase().contains("token"), stored);
        assertFalse(stored.contains("reviewLink"), "the link value itself is never stored: " + stored);
    }

    @Test
    void reviewLinkAsAVariable_isRefused() throws Exception {
        Map<String, Object> body = body();
        ((Map<String, Object>) body.get("variables")).put("reviewLink", "https://careers.example.test/offers/review/x");

        intake(body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details", hasItem(
                        "variables.reviewLink is not allowed: links, URLs, tokens and secrets must never be sent as variables")));
        assertEquals(0, count());
    }

    @Test
    void reviewUrlOrTokenAsALinkReference_isRefused() throws Exception {
        for (String linkRef : new String[]{"https://careers.example.test/offer-review?token=abc",
                "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln"}) {
            Map<String, Object> body = body();
            body.put("secureLinks", Map.of("review", Map.of("resolver", "offer-service", "linkRef", linkRef)));

            intake(body).andExpect(status().isBadRequest());
        }
        assertEquals(0, count());
    }

    @Test
    void otherOfferTypes_areStillUnsupported() throws Exception {
        for (String type : new String[]{"OFFER_ACCEPTED", "OFFER_DECLINED", "OFFER_CREATED", "INTAKE_TEST"}) {
            Map<String, Object> body = body();
            body.put("notificationType", type);

            intake(body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.details", hasItem("notificationType is not a supported notification type")));
        }
        assertEquals(0, count());
    }

    private Map<String, Object> body() {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("type", "CANDIDATE");
        recipient.put("id", "501");
        recipient.put("email", "candidate@example.com");
        recipient.put("name", "Asha Candidate");

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("candidateName", "Asha Candidate");
        variables.put("jobTitle", "Backend Engineer");
        variables.put("offerExpiresAt", "20 October 2026, 6:30 PM IST");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId.toString());
        body.put("sourceService", "offer-service");
        body.put("notificationType", "OFFER_REVIEW_LINK");
        body.put("templateVersion", 1);
        body.put("recipient", recipient);
        body.put("variables", variables);
        body.put("secureLinks", Map.of("review", Map.of("resolver", "offer-service", "linkRef", "offer-7f3c9a2b")));
        body.put("occurredAt", "2026-10-07T09:15:30+05:30");
        return body;
    }

    private ResultActions intake(Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/internal/v1/notifications")
                .header("Authorization", "Bearer " + sign(validClaims(eventId), OFFER_SERVICE_KEYS.getPrivate()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(body)));
    }

    private int count() {
        return jdbcTemplate.queryForObject("select count(*) from notifications", Integer.class);
    }
}
