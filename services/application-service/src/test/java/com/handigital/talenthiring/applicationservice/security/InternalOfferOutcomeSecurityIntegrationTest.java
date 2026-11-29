package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 10B step 1: the /internal/** service boundary end to end — real
 * filter chains (internal + staff), real controller/service, real
 * Testcontainers PostgreSQL (TestDatabaseIsolation).
 *
 * Offer Service's key pair is generated here and its public half configured
 * through offer-service.jwt.public-key, exactly as an environment would.
 * Staff tokens are signed with auth-service's real dev key (as in
 * ProductionJwtKeyVerificationTest), so they are genuinely valid staff JWTs.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InternalOfferOutcomeSecurityIntegrationTest {

    private static final KeyPair OFFER_SERVICE_KEYS = generateRsa();
    private static final KeyPair UNTRUSTED_KEYS = generateRsa();

    /** The candidate-facing offer token secret's default (Offer Service, HS256). */
    private static final String OFFER_PUBLIC_TOKEN_SECRET = "local-development-offer-public-token-secret-change-me";

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final int CANDIDATE_ID = 501;
    private static final UUID JOB_ID = UUID.fromString("d9e8141a-2a93-4e3e-8a14-2a6c93055260");

    @DynamicPropertySource
    static void offerServicePublicKey(DynamicPropertyRegistry registry) {
        registry.add("offer-service.jwt.public-key", () -> pem(OFFER_SERVICE_KEYS));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID applicationA;
    private UUID applicationB;
    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void seed() {
        jdbcTemplate.update("delete from application_status_history");
        jdbcTemplate.update("delete from applications");
        applicationA = save(TENANT_A, CANDIDATE_ID, JOB_ID).getId();
        applicationB = save(TENANT_B, CANDIDATE_ID, JOB_ID).getId();
    }

    // ============================================================ AUTHENTICATION

    @Test
    void noToken_is401() throws Exception {
        postOutcome(applicationA, null, body(eventId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @Test
    void staffAccessJwt_is401_asBearerAndAsCookie() throws Exception {
        String staff = staffToken(TENANT_A);

        postOutcome(applicationA, staff, body(eventId)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(path(applicationA))
                        .cookie(new Cookie("auth_access", staff))
                        .contentType(MediaType.APPLICATION_JSON).content(body(eventId)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void candidatePublicOfferToken_is401() throws Exception {
        // Even shaped exactly like a service token, an HS256 token signed with the
        // candidate-facing secret must never authenticate here.
        String publicToken = Jwts.builder()
                .claims(serviceClaims(applicationA, eventId))
                .signWith(Keys.hmacShaKeyFor(OFFER_PUBLIC_TOKEN_SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        postOutcome(applicationA, publicToken, body(eventId)).andExpect(status().isUnauthorized());
    }

    @Test
    void hmacTokenKeyedWithTheRsaPublicKey_is401() throws Exception {
        // Classic RS256 → HS256 algorithm confusion.
        String confused = Jwts.builder()
                .claims(serviceClaims(applicationA, eventId))
                .signWith(Keys.hmacShaKeyFor(OFFER_SERVICE_KEYS.getPublic().getEncoded()))
                .compact();

        postOutcome(applicationA, confused, body(eventId)).andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSignedWithTheWrongKey_is401() throws Exception {
        String forged = sign(serviceClaims(applicationA, eventId), UNTRUSTED_KEYS.getPrivate());

        postOutcome(applicationA, forged, body(eventId)).andExpect(status().isUnauthorized());
    }

    @Test
    void authServiceSignedTokenWithServiceClaims_is401() throws Exception {
        // auth-service's key signs staff tokens; it must not be able to mint service tokens.
        String authSigned = sign(serviceClaims(applicationA, eventId), authServicePrivateKey());

        postOutcome(applicationA, authSigned, body(eventId)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud", "type", "sub"})
    void wrongIssuerAudienceTypeOrSubject_is401(String claim) throws Exception {
        Map<String, Object> claims = serviceClaims(applicationA, eventId);
        claims.put(claim, switch (claim) {
            case "iss" -> "auth-service";
            case "aud" -> "candidate-service";
            case "type" -> "access";
            default -> "someone-else";
        });

        postOutcome(applicationA, sign(claims, OFFER_SERVICE_KEYS.getPrivate()), body(eventId))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud", "type", "sub", "tenantId", "applicationId", "eventId", "exp", "iat"})
    void missingRequiredClaim_is401(String claim) throws Exception {
        Map<String, Object> claims = serviceClaims(applicationA, eventId);
        claims.remove(claim);

        postOutcome(applicationA, sign(claims, OFFER_SERVICE_KEYS.getPrivate()), body(eventId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredServiceToken_is401() throws Exception {
        Map<String, Object> claims = serviceClaims(applicationA, eventId);
        claims.put("iat", Date.from(Instant.now().minusSeconds(300)));
        claims.put("exp", Date.from(Instant.now().minusSeconds(120)));

        postOutcome(applicationA, sign(claims, OFFER_SERVICE_KEYS.getPrivate()), body(eventId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void longLivedServiceToken_is401() throws Exception {
        Map<String, Object> claims = serviceClaims(applicationA, eventId);
        claims.put("exp", Date.from(Instant.now().plusSeconds(3600)));

        postOutcome(applicationA, sign(claims, OFFER_SERVICE_KEYS.getPrivate()), body(eventId))
                .andExpect(status().isUnauthorized());
    }

    // ============================================================= AUTHORIZATION

    @ParameterizedTest
    @ValueSource(strings = {"application.offer-outcome:read", "something.else", ""})
    void wrongOrMissingScope_is403(String scope) throws Exception {
        Map<String, Object> claims = serviceClaims(applicationA, eventId);
        if (scope.isEmpty()) {
            claims.remove("scope");
        } else {
            claims.put("scope", scope);
        }

        postOutcome(applicationA, sign(claims, OFFER_SERVICE_KEYS.getPrivate()), body(eventId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
    }

    @Test
    void validServiceToken_cannotUseOtherInternalMethodsOrPaths() throws Exception {
        String token = serviceToken(applicationA, eventId);

        mockMvc.perform(get(path(applicationA)).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/internal/v1/anything").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // ================================================================ REACHABILITY

    @Test
    void validServiceToken_reachesTheEndpoint_andTheOutcomeIsApplied() throws Exception {
        // Step 2 replaced the step-1 501 placeholder with the real transition.
        postOutcome(applicationA, serviceToken(applicationA, eventId), body(eventId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.applicationStatus").value("OFFER_ACCEPTED"));

        assertEquals("OFFER_ACCEPTED", jdbcTemplate.queryForObject(
                "select status from applications where id = ?", String.class, applicationA));
        assertEquals(1, jdbcTemplate.queryForObject("select count(*) from application_status_history", Integer.class));
    }

    @Test
    void serviceToken_cannotAccessStaffApplicationEndpoints() throws Exception {
        String token = serviceToken(applicationA, eventId);

        mockMvc.perform(get("/api/v1/applications/" + applicationA).header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/applications").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/api/v1/applications/" + applicationA + "/status")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"offer.decline\",\"reason\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        assertEquals("SELECTED", jdbcTemplate.queryForObject(
                "select status from applications where id = ?", String.class, applicationA));
    }

    @Test
    void staffJwt_stillWorksOnStaffEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/applications/" + applicationA)
                        .header("Authorization", "Bearer " + staffToken(TENANT_A)))
                .andExpect(status().isOk());
    }

    // ======================================================== TENANT AND BINDING

    @Test
    void tenantComesOnlyFromTheToken_otherTenantsApplicationIs404() throws Exception {
        // Token for tenant A naming tenant B's application; the body even claims tenant B.
        String token = sign(serviceClaims(applicationB, eventId, TENANT_A), OFFER_SERVICE_KEYS.getPrivate());
        String bodyClaimingTenantB = body(eventId).replace("{", "{\"tenantId\":\"" + TENANT_B + "\",");

        mockMvc.perform(post(path(applicationB))
                        .header("Authorization", "Bearer " + token)
                        .header("X-Tenant-ID", TENANT_B)
                        .contentType(MediaType.APPLICATION_JSON).content(bodyClaimingTenantB))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString(TENANT_B))))
                .andExpect(content().string(not(containsString(applicationB.toString()))));
    }

    @Test
    void tokenBoundToAnotherApplication_is403() throws Exception {
        String tokenForA = serviceToken(applicationA, eventId);
        // A different candidate: one live application per tenant/candidate/job is enforced.
        UUID otherApplicationInTenantA = save(TENANT_A, CANDIDATE_ID + 1, JOB_ID).getId();

        postOutcome(otherApplicationInTenantA, tokenForA, body(eventId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SERVICE_TOKEN_BINDING_MISMATCH"));
    }

    @Test
    void tokenBoundToAnotherEvent_is403() throws Exception {
        String token = serviceToken(applicationA, eventId);

        postOutcome(applicationA, token, body(UUID.randomUUID()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SERVICE_TOKEN_BINDING_MISMATCH"));
    }

    // ================================================================ VALIDATION

    @Test
    void candidateOrJobThatDoesNotMatchTheApplication_is409() throws Exception {
        String token = serviceToken(applicationA, eventId);

        postOutcome(applicationA, token, body(eventId, 999, JOB_ID, "OfferAccepted", "ACCEPTED"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_OUTCOME_CONFLICT"));
        postOutcome(applicationA, token, body(eventId, CANDIDATE_ID, UUID.randomUUID(), "OfferAccepted", "ACCEPTED"))
                .andExpect(status().isConflict());
    }

    @Test
    void inconsistentOrMalformedBody_is400() throws Exception {
        String token = serviceToken(applicationA, eventId);

        postOutcome(applicationA, token, body(eventId, CANDIDATE_ID, JOB_ID, "OfferAccepted", "DECLINED"))
                .andExpect(status().isBadRequest());
        postOutcome(applicationA, token, body(eventId, CANDIDATE_ID, JOB_ID, "OfferWithdrawn", "WITHDRAWN"))
                .andExpect(status().isBadRequest());
        postOutcome(applicationA, token, body(eventId).replace("\"eventVersion\":1", "\"eventVersion\":2"))
                .andExpect(status().isBadRequest());
        postOutcome(applicationA, token, body(eventId).replace("\"actorType\":\"CANDIDATE\"", "\"actorType\":\"STAFF\""))
                .andExpect(status().isBadRequest());
        postOutcome(applicationA, token, "{\"eventId\":\"" + eventId + "\"}")
                .andExpect(status().isBadRequest());
    }

    // =================================================================== HELPERS

    private ResultActions postOutcome(UUID applicationId, String token, String json) throws Exception {
        var request = post(path(applicationId)).contentType(MediaType.APPLICATION_JSON).content(json);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private static String path(UUID applicationId) {
        return "/internal/v1/applications/" + applicationId + "/offer-outcome";
    }

    private static String body(UUID eventId) {
        return body(eventId, CANDIDATE_ID, JOB_ID, "OfferAccepted", "ACCEPTED");
    }

    private static String body(UUID eventId, int candidateId, UUID jobId, String eventType, String outcome) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"offerId":"%s",
                 "candidateId":%d,"jobId":"%s","outcome":"%s","reason":null,
                 "actorType":"CANDIDATE","occurredAt":"2026-10-07T09:00:00+05:30"}"""
                .formatted(eventId, eventType, UUID.randomUUID(), candidateId, jobId, outcome);
    }

    private static Map<String, Object> serviceClaims(UUID applicationId, UUID eventId) {
        return serviceClaims(applicationId, eventId, TENANT_A);
    }

    private static Map<String, Object> serviceClaims(UUID applicationId, UUID eventId, String tenantId) {
        Instant now = Instant.now();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "offer-service");
        claims.put("aud", "application-service");
        claims.put("sub", "offer-service");
        claims.put("type", "service");
        claims.put("scope", "application.offer-outcome:write");
        claims.put("tenantId", tenantId);
        claims.put("applicationId", applicationId.toString());
        claims.put("eventId", eventId.toString());
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("iat", Date.from(now));
        claims.put("exp", Date.from(now.plusSeconds(60)));
        return claims;
    }

    private static String serviceToken(UUID applicationId, UUID eventId) {
        return sign(serviceClaims(applicationId, eventId), OFFER_SERVICE_KEYS.getPrivate());
    }

    private static String sign(Map<String, Object> claims, PrivateKey key) {
        return Jwts.builder().claims(claims).signWith(key, Jwts.SIG.RS256).compact();
    }

    private static String staffToken(String tenantId) throws Exception {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject("1")
                .claim("type", "access")
                .claim("username", "hr.user")
                .claim("userType", "HR_MANAGER")
                .claim("tenantId", tenantId)
                .claim("permissions", List.of("candidate.view", "candidate.move", "offer.manage", "offer.view"))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(600)))
                .signWith(authServicePrivateKey(), Jwts.SIG.RS256)
                .compact();
    }

    /** auth-service's dev private key, as ProductionJwtKeyVerificationTest loads it. */
    private static PrivateKey authServicePrivateKey() throws Exception {
        String pem = Files.readString(Path.of("../auth-service/src/main/resources/keys/private_key.pem"))
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
    }

    private Application save(String tenantId, int candidateId, UUID jobId) {
        Application application = new Application();
        application.setTenantId(tenantId);
        application.setCandidateId(candidateId);
        application.setJobId(jobId);
        application.setSource("portal");
        application.setStatus("SELECTED");
        return applicationRepository.save(application);
    }

    private static String pem(KeyPair keys) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(keys.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    private static KeyPair generateRsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
