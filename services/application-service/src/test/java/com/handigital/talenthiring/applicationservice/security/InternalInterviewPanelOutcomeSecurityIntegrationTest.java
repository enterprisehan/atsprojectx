package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.config.InterviewServiceKeyConfig;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The new /internal/** endpoint end to end, real filter chains and database. Each
 * calling service has its own key and scopes, and no token of one is any use for
 * the other's endpoint.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InternalInterviewPanelOutcomeSecurityIntegrationTest extends InterviewPanelOutcomeTestSupport {

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        registry.add("interview-service.jwt.public-key", () -> pem(INTERVIEW_SERVICE_KEYS));
        registry.add("offer-service.jwt.public-key", () -> pem(OFFER_SERVICE_KEYS));
    }

    private UUID applicationA;
    private UUID applicationB;
    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void seed() {
        cleanDatabase();
        applicationA = save(TENANT_A, "L1_SCHEDULE").getId();
        applicationB = save(TENANT_B, "L1_SCHEDULE").getId();
    }

    private String body() {
        return body(eventId, applicationA, "l1.feedback");
    }

    private void assertNothingMoved() {
        assertEquals("L1_SCHEDULE", statusOf(applicationA));
        assertEquals(0, historyRows(applicationA));
    }

    @Test
    void aValidToken_isAccepted() throws Exception {
        postOutcome(applicationA, token(applicationA, eventId), body())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.applicationId").value(applicationA.toString()));
        assertEquals("L1_FEEDBACK", statusOf(applicationA));
    }

    @Test
    void noToken_is401() throws Exception {
        postOutcome(applicationA, null, body())
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
        assertNothingMoved();
    }

    @Test
    void anUntrustedKey_is401() throws Exception {
        postOutcome(applicationA, sign(claims(applicationA, eventId, TENANT_A), UNTRUSTED_KEYS.getPrivate()), body())
                .andExpect(status().isUnauthorized());
        assertNothingMoved();
    }

    @Test
    void offerServicesKey_claimingToBeInterviewService_is401() throws Exception {
        postOutcome(applicationA, sign(claims(applicationA, eventId, TENANT_A), OFFER_SERVICE_KEYS.getPrivate()), body())
                .andExpect(status().isUnauthorized());
        assertNothingMoved();
    }

    @Test
    void interviewServicesKey_claimingToBeOfferService_is401() throws Exception {
        Map<String, Object> claims = claims(applicationA, eventId, TENANT_A);
        claims.put("iss", "offer-service");
        claims.put("sub", "offer-service");
        claims.put("scope", "application.offer-outcome:write");

        postOutcome(applicationA, sign(claims, INTERVIEW_SERVICE_KEYS.getPrivate()), body())
                .andExpect(status().isUnauthorized());
        assertNothingMoved();
    }

    @Test
    void offerServicesOwnToken_withThisScope_is403() throws Exception {
        Map<String, Object> claims = claims(applicationA, eventId, TENANT_A);
        claims.put("iss", "offer-service");
        claims.put("sub", "offer-service");

        postOutcome(applicationA, sign(claims, OFFER_SERVICE_KEYS.getPrivate()), body())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        assertNothingMoved();
    }

    @Test
    void interviewServicesOwnToken_cannotUseOfferServicesEndpoints() throws Exception {
        Map<String, Object> claims = claims(applicationA, eventId, TENANT_A);
        claims.put("scope", "application.offer-outcome:write application.hiring-outcome:write");
        String token = sign(claims, INTERVIEW_SERVICE_KEYS.getPrivate());

        for (String endpoint : new String[] {"offer-outcome", "hiring-outcome"}) {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .post("/internal/v1/applications/" + applicationA + "/" + endpoint)
                            .header("Authorization", "Bearer " + token)
                            .contentType("application/json").content("{}"))
                    .andExpect(status().isForbidden());
        }
        postOutcome(applicationA, token, body()).andExpect(status().isForbidden());
        assertNothingMoved();
    }

    @Test
    void theWrongScope_is403() throws Exception {
        Map<String, Object> claims = claims(applicationA, eventId, TENANT_A);
        claims.put("scope", "something.else:write");

        postOutcome(applicationA, sign(claims, INTERVIEW_SERVICE_KEYS.getPrivate()), body())
                .andExpect(status().isForbidden());
        assertNothingMoved();
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud", "sub", "type"})
    void theWrongIdentityClaim_is401(String claim) throws Exception {
        Map<String, Object> claims = claims(applicationA, eventId, TENANT_A);
        claims.put(claim, "something-else");

        postOutcome(applicationA, sign(claims, INTERVIEW_SERVICE_KEYS.getPrivate()), body())
                .andExpect(status().isUnauthorized());
        assertNothingMoved();
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenantId", "applicationId", "eventId", "iat", "exp"})
    void aMissingRequiredClaim_is401(String claim) throws Exception {
        Map<String, Object> claims = claims(applicationA, eventId, TENANT_A);
        claims.remove(claim);

        postOutcome(applicationA, sign(claims, INTERVIEW_SERVICE_KEYS.getPrivate()), body())
                .andExpect(status().isUnauthorized());
        assertNothingMoved();
    }

    @Test
    void anExpiredToken_is401() throws Exception {
        Map<String, Object> claims = claims(applicationA, eventId, TENANT_A);
        Instant past = Instant.now().minusSeconds(300);
        claims.put("iat", Date.from(past));
        claims.put("exp", Date.from(past.plusSeconds(60)));

        postOutcome(applicationA, sign(claims, INTERVIEW_SERVICE_KEYS.getPrivate()), body())
                .andExpect(status().isUnauthorized());
        assertNothingMoved();
    }

    @Test
    void aLongLivedToken_is401() throws Exception {
        Map<String, Object> claims = claims(applicationA, eventId, TENANT_A);
        claims.put("exp", Date.from(Instant.now().plusSeconds(3600)));

        postOutcome(applicationA, sign(claims, INTERVIEW_SERVICE_KEYS.getPrivate()), body())
                .andExpect(status().isUnauthorized());
        assertNothingMoved();
    }

    @Test
    void hmacTokenKeyedWithTheRsaPublicKey_is401() throws Exception {
        String confused = Jwts.builder()
                .claims(claims(applicationA, eventId, TENANT_A))
                .signWith(Keys.hmacShaKeyFor(INTERVIEW_SERVICE_KEYS.getPublic().getEncoded()))
                .compact();

        postOutcome(applicationA, confused, body()).andExpect(status().isUnauthorized());
        assertNothingMoved();
    }

    @Test
    void aTokenForAnotherApplication_is403() throws Exception {
        postOutcome(applicationA, token(applicationB, eventId), body())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SERVICE_TOKEN_BINDING_MISMATCH"));
        assertNothingMoved();
    }

    @Test
    void aTokenForAnotherEvent_is403() throws Exception {
        postOutcome(applicationA, token(applicationA, UUID.randomUUID()), body())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SERVICE_TOKEN_BINDING_MISMATCH"));
        assertNothingMoved();
    }

    @Test
    void aBodyNamingAnotherApplication_is400() throws Exception {
        postOutcome(applicationA, token(applicationA, eventId), body(eventId, applicationB, "l1.feedback"))
                .andExpect(status().isBadRequest());
        assertNothingMoved();
    }

    @Test
    void anotherTenantsApplication_is404_andIsNotTouched() throws Exception {
        postOutcome(applicationB, token(applicationB, eventId, TENANT_A), body(eventId, applicationB, "l1.feedback"))
                .andExpect(status().isNotFound());
        assertEquals("L1_SCHEDULE", statusOf(applicationB));
    }

    @ParameterizedTest
    @ValueSource(strings = {"l1.select", "hm.approve", "offer.accept", "nonsense"})
    void anythingButAFeedbackAction_is400(String action) throws Exception {
        postOutcome(applicationA, token(applicationA, eventId), body(eventId, applicationA, action))
                .andExpect(status().isBadRequest());
        assertNothingMoved();
    }

    @Test
    void anUnsupportedVersion_is400() throws Exception {
        postOutcome(applicationA, token(applicationA, eventId), body().replace("\"eventVersion\":1", "\"eventVersion\":2"))
                .andExpect(status().isBadRequest());
        assertNothingMoved();
    }

    @Test
    void aMissingKeyMeansAClosedBoundary_notAnOpenOne() throws Exception {
        assertNull(new InterviewServiceKeyConfig().interviewServiceVerificationKey("").key());
    }

    @Test
    void aMissingKeyFile_failsStartup() {
        assertThrows(IllegalStateException.class,
                () -> new InterviewServiceKeyConfig().interviewServiceVerificationKey("/no/such/key.pem"));
    }
}
