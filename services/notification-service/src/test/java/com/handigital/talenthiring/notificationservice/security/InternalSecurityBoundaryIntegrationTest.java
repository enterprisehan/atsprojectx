package com.handigital.talenthiring.notificationservice.security;

import com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.TENANT;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 11B step 3: the real filter chains end to end. Offer Service's key pair
 * is generated here and its public half configured through
 * offer-service.jwt.public-key, exactly as an environment would.
 *
 * These tests send an empty body, so a request the chain lets through is
 * answered by intake validation: "passes security" is asserted as "neither 401
 * nor 403". The principal and authorities the filter builds are asserted
 * directly in ServiceTokenAuthenticationFilterTest; the intake API itself in
 * NotificationIntakeIntegrationTest.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InternalSecurityBoundaryIntegrationTest {

    private static final KeyPair OFFER_SERVICE_KEYS = rsa(2048);
    private static final KeyPair UNTRUSTED_KEYS = rsa(2048);
    private static final KeyPair AUTH_SERVICE_KEYS = rsa(2048);

    private static final String NOTIFICATIONS = SecurityConfig.NOTIFICATIONS_PATH;

    @DynamicPropertySource
    static void offerServicePublicKey(DynamicPropertyRegistry registry) {
        registry.add("offer-service.jwt.public-key", () -> ServiceTokens.publicKeyPem(OFFER_SERVICE_KEYS));
    }

    /** The chain let the request through: whatever answered, it was not the security layer. */
    private static final ResultMatcher PASSED_SECURITY = result -> {
        int status = result.getResponse().getStatus();
        assertNotEquals(401, status, "rejected as unauthenticated");
        assertNotEquals(403, status, "rejected as forbidden");
    };

    @Autowired
    private MockMvc mockMvc;

    private final UUID eventId = UUID.randomUUID();

    // ============================================================ AUTHENTICATED

    @Test
    void validOfferServiceToken_passesTheInternalChain() throws Exception {
        postNotification(token(validClaims(eventId))).andExpect(PASSED_SECURITY);
    }

    @Test
    void expiredWithinClockSkew_isStillAccepted() throws Exception {
        postNotification(token(window(-80, -20))).andExpect(PASSED_SECURITY);
    }

    // ========================================================== AUTHENTICATION

    @Test
    void noToken_is401_withAuthErrorEnvelope() throws Exception {
        mockMvc.perform(post(NOTIFICATIONS).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"))
                .andExpect(jsonPath("$.message").value("Not authenticated."))
                .andExpect(jsonPath("$.path").value(NOTIFICATIONS))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud", "sub", "type"})
    void wrongIssuerAudienceSubjectOrType_is401(String claim) throws Exception {
        Map<String, Object> claims = validClaims(eventId);
        claims.put(claim, switch (claim) {
            case "iss" -> "application-service";
            case "aud" -> "application-service";
            case "sub" -> "someone-else";
            default -> "access";
        });

        postNotification(token(claims)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenantId", "eventId", "jti", "iat", "exp"})
    void missingRequiredClaim_is401(String claim) throws Exception {
        Map<String, Object> claims = validClaims(eventId);
        claims.remove(claim);

        postNotification(token(claims)).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidEventId_is401() throws Exception {
        Map<String, Object> claims = validClaims(eventId);
        claims.put("eventId", "not-a-uuid");

        postNotification(token(claims)).andExpect(status().isUnauthorized());
    }

    @Test
    void expiredBeyondSkew_orLongLived_is401() throws Exception {
        postNotification(token(window(-100, -40))).andExpect(status().isUnauthorized());
        postNotification(token(window(0, 301))).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongSigningKey_is401() throws Exception {
        postNotification(sign(validClaims(eventId), UNTRUSTED_KEYS.getPrivate())).andExpect(status().isUnauthorized());
    }

    @Test
    void nonRs256Token_is401() throws Exception {
        postNotification(sign(validClaims(eventId), OFFER_SERVICE_KEYS.getPrivate(), Jwts.SIG.RS512))
                .andExpect(status().isUnauthorized());
        postNotification(Jwts.builder().claims(validClaims(eventId))
                .signWith(Keys.hmacShaKeyFor(OFFER_SERVICE_KEYS.getPublic().getEncoded()), Jwts.SIG.HS256)
                .compact())
                .andExpect(status().isUnauthorized());
    }

    @Test
    void failureResponse_neverLeaksTokenOrParserDetails() throws Exception {
        String forged = sign(validClaims(eventId), UNTRUSTED_KEYS.getPrivate());

        postNotification(forged)
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(not(containsString(forged))))
                .andExpect(content().string(not(containsString(TENANT))))
                .andExpect(content().string(not(containsString(eventId.toString()))))
                .andExpect(content().string(not(containsString("signature"))))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    // ===================================================== OTHER TOKEN TYPES

    @Test
    void staffAccessJwt_is401_asBearer() throws Exception {
        postNotification(staffToken()).andExpect(status().isUnauthorized());
    }

    @Test
    void staffShapedTokenSignedWithTheTrustedKey_is401() throws Exception {
        // Even Offer's own key cannot turn a staff-shaped token into a service token.
        Map<String, Object> staffClaims = staffClaims();
        postNotification(sign(staffClaims, OFFER_SERVICE_KEYS.getPrivate())).andExpect(status().isUnauthorized());
    }

    @Test
    void offerPublicReviewToken_is401() throws Exception {
        String publicToken = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .id(UUID.randomUUID().toString())
                .claim("type", "offer_public")
                .claim("tenantId", TENANT)
                .issuedAt(new Date())
                .expiration(Date.from(Instant.now().plusSeconds(3600)))
                .signWith(Keys.hmacShaKeyFor("local-development-offer-public-token-secret-change-me"
                        .getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();

        postNotification(publicToken).andExpect(status().isUnauthorized());
    }

    @Test
    void candidateActivationToken_is401() throws Exception {
        // Auth's activation token is an opaque random secret, not a JWT.
        postNotification("q8xJ2m3N4bV5cX6zL7kJ8hG9fD0sA1pO2iU3yT4rE5w").andExpect(status().isUnauthorized());
    }

    @Test
    void validServiceToken_inACookie_is401() throws Exception {
        String valid = token(validClaims(eventId));

        mockMvc.perform(post(NOTIFICATIONS).cookie(new Cookie("auth_access", valid))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(NOTIFICATIONS).cookie(new Cookie("Authorization", "Bearer " + valid))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validServiceToken_asQueryParameter_is401() throws Exception {
        String valid = token(validClaims(eventId));

        mockMvc.perform(post(NOTIFICATIONS).param("token", valid).param("access_token", valid)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void nonBearerAuthorizationScheme_is401() throws Exception {
        mockMvc.perform(post(NOTIFICATIONS).header("Authorization", token(validClaims(eventId)))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    // ============================================================= AUTHORIZATION

    @ParameterizedTest
    @ValueSource(strings = {"notification.notifications:read", "application.offer-outcome:write", ""})
    void wrongOrMissingScope_is403(String scope) throws Exception {
        Map<String, Object> claims = validClaims(eventId);
        if (scope.isEmpty()) {
            claims.remove("scope");
        } else {
            claims.put("scope", scope);
        }

        postNotification(token(claims))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"))
                .andExpect(jsonPath("$.path").value(NOTIFICATIONS));
    }

    @Test
    void validServiceToken_cannotUseOtherMethodsOrInternalPaths() throws Exception {
        String valid = token(validClaims(eventId));

        mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + valid))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(NOTIFICATIONS).header("Authorization", "Bearer " + valid))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/internal/v1/anything").header("Authorization", "Bearer " + valid))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(NOTIFICATIONS + "/extra").header("Authorization", "Bearer " + valid))
                .andExpect(status().isForbidden());
    }

    @Test
    void otherInternalPaths_withoutToken_are401() throws Exception {
        mockMvc.perform(get(NOTIFICATIONS)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/internal/v1/anything")).andExpect(status().isUnauthorized());
    }

    // ================================================================ FALLBACK

    @Test
    void actuatorHealth_isPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void everythingElse_isDenied_evenWithAValidServiceToken() throws Exception {
        String valid = token(validClaims(eventId));

        for (String path : new String[]{"/", "/api/v1/notifications", "/actuator", "/actuator/info",
                "/actuator/health/liveness", "/error"}) {
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
            mockMvc.perform(get(path).header("Authorization", "Bearer " + valid))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(post("/actuator/health")).andExpect(status().isUnauthorized());
    }

    // ================================================================= helpers

    private ResultActions postNotification(String bearer) throws Exception {
        return mockMvc.perform(post(NOTIFICATIONS)
                .header("Authorization", "Bearer " + bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    private static String token(Map<String, Object> claims) {
        return sign(claims, OFFER_SERVICE_KEYS.getPrivate());
    }

    private Map<String, Object> window(long issuedAtOffsetSeconds, long expiresAtOffsetSeconds) {
        Instant now = Instant.now();
        Map<String, Object> claims = validClaims(eventId);
        claims.put("iat", Date.from(now.plusSeconds(issuedAtOffsetSeconds)));
        claims.put("exp", Date.from(now.plusSeconds(expiresAtOffsetSeconds)));
        return claims;
    }

    /** The claim set auth-service puts in a staff access JWT. */
    private static Map<String, Object> staffClaims() {
        Instant now = Instant.now();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", "42");
        claims.put("type", "access");
        claims.put("username", "recruiter@example.com");
        claims.put("userType", "RECRUITER");
        claims.put("tenantId", TENANT);
        claims.put("permissions", java.util.List.of("candidate.view", "offer.manage"));
        claims.put("iat", Date.from(now));
        claims.put("exp", Date.from(now.plusSeconds(3600)));
        return claims;
    }

    private static String staffToken() {
        return sign(staffClaims(), AUTH_SERVICE_KEYS.getPrivate());
    }
}
