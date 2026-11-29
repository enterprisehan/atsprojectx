package com.handigital.talenthiring.notificationservice.controller;

import com.handigital.talenthiring.notificationservice.repository.NotificationRepository;
import com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens;
import com.handigital.talenthiring.notificationservice.testsupport.TestNotificationTypes;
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
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static com.handigital.talenthiring.notificationservice.testsupport.TestNotificationTypes.TEST_TYPE;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 11B step 5: POST /internal/v1/notifications end to end — real filter
 * chains, controller, validation, idempotency and Testcontainers PostgreSQL.
 * Not @Transactional: the concurrency tests need real commits, so the table is
 * emptied before each test instead.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestNotificationTypes.class)
class NotificationIntakeIntegrationTest {

    private static final KeyPair OFFER_SERVICE_KEYS = rsa(2048);
    private static final String PATH = "/internal/v1/notifications";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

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

    @Autowired
    private NotificationRepository notificationRepository;

    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void emptyTable() {
        jdbcTemplate.update("delete from notifications");
    }

    // ================================================================ ACCEPTED

    @Test
    void validRequest_is202_andStoresOneQueuedRowWithTrustedValues() throws Exception {
        String body = json(body());

        MvcResult result = intake(token(TENANT_A), body)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.message").value("Notification accepted."))
                .andExpect(jsonPath("$.notificationId").exists())
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.requestFingerprint").doesNotExist())
                .andReturn();
        UUID id = UUID.fromString(jsonMapper.readTree(result.getResponse().getContentAsString())
                .get("notificationId").asString());

        Map<String, Object> row = jdbcTemplate.queryForMap("select * from notifications where id = ?", id);
        assertEquals(TENANT_A, row.get("tenant_id"));
        assertEquals("offer-service", row.get("source_service"));
        assertEquals(eventId, row.get("source_event_id"));
        assertEquals(TEST_TYPE, row.get("notification_type"));
        assertEquals(2, row.get("template_version"));
        assertEquals("CANDIDATE", row.get("recipient_type"));
        assertEquals("501", row.get("recipient_id"));
        assertEquals("candidate@example.com", row.get("recipient_email"));
        assertEquals("Test Candidate", row.get("recipient_name"));
        assertEquals("QUEUED", row.get("status"));
        assertEquals("corr-123", row.get("correlation_id"));
        assertTrue(((String) row.get("request_fingerprint")).matches("[0-9a-f]{64}"));
        assertTrue(jdbcTemplate.queryForObject("""
                        select variables = '{"candidateName": "Test Candidate", "attempt": 2, "urgent": true}'::jsonb
                           and secure_links = '{"review": {"resolver": "offer-service", "linkRef": "opaque-reference-123"}}'::jsonb
                           and occurred_at = '2026-10-07T09:15:30+05:30'::timestamptz
                        from notifications where id = ?""", Boolean.class, id));
        assertEquals(1, count());
    }

    @Test
    void tenantComesFromTheToken_notFromHeaders() throws Exception {
        mockMvc.perform(post(PATH).header("Authorization", "Bearer " + token(TENANT_A))
                        .header("X-Tenant-Id", TENANT_B).header("X-Tenant-ID", TENANT_B)
                        .contentType(MediaType.APPLICATION_JSON).content(json(body())))
                .andExpect(status().isAccepted());

        assertEquals(List.of(TENANT_A), jdbcTemplate.queryForList("select tenant_id from notifications", String.class));
    }

    @Test
    void sameRequestFromAnotherTenant_isItsOwnNotification_notADuplicate() throws Exception {
        String body = json(body());
        UUID first = notificationId(intake(token(TENANT_A), body).andExpect(status().isAccepted()));
        UUID second = notificationId(intake(token(TENANT_B), body).andExpect(status().isAccepted()));

        assertFalse(first.equals(second));
        assertEquals(2, count());
        assertFalse(notificationRepository.existsByTenantIdAndId(TENANT_B, first));
        assertTrue(notificationRepository.existsByTenantIdAndId(TENANT_A, first));
    }

    @Test
    void optionalFieldsMayBeOmitted() throws Exception {
        Map<String, Object> body = body();
        body.remove("templateVersion");
        body.remove("secureLinks");
        body.remove("correlationId");
        ((Map<String, Object>) body.get("recipient")).remove("name");
        body.put("variables", Map.of());

        intake(token(TENANT_A), json(body)).andExpect(status().isAccepted());
        assertTrue(jdbcTemplate.queryForObject("""
                select template_version is null and secure_links is null and correlation_id is null
                   and recipient_name is null and variables = '{}'::jsonb from notifications""", Boolean.class));
    }

    @Test
    void correlationId_isStoredTrimmed() throws Exception {
        Map<String, Object> body = body();
        body.put("correlationId", "  corr-123  ");

        intake(token(TENANT_A), json(body)).andExpect(status().isAccepted());
        assertEquals("corr-123", jdbcTemplate.queryForObject("select correlation_id from notifications", String.class));
    }

    // ============================================================ IDEMPOTENCY

    @Test
    void exactReplay_is200_withTheSameId_andNoSecondRow() throws Exception {
        String body = json(body());
        UUID first = notificationId(intake(token(TENANT_A), body).andExpect(status().isAccepted()));

        UUID replay = notificationId(intake(token(TENANT_A), body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ALREADY_ACCEPTED")));

        assertEquals(first, replay);
        assertEquals(1, count());
    }

    @Test
    void semanticallyIdenticalReplay_withReorderedKeysAndAnotherOffset_isStillAReplay() throws Exception {
        intake(token(TENANT_A), json(body())).andExpect(status().isAccepted());

        Map<String, Object> reordered = body();
        reordered.put("variables", new LinkedHashMap<>(Map.of(
                "urgent", true, "attempt", 2.0, "candidateName", "Test Candidate")));
        reordered.put("occurredAt", "2026-10-07T03:45:30Z");

        intake(token(TENANT_A), json(reordered)).andExpect(status().isOk());
        assertEquals(1, count());
    }

    @Test
    void sameIdentityWithChangedContent_is409_andTheRowIsUntouched() throws Exception {
        intake(token(TENANT_A), json(body())).andExpect(status().isAccepted());
        String before = jdbcTemplate.queryForObject("select request_fingerprint from notifications", String.class);

        Map<String, Object> changed = body();
        changed.put("variables", Map.of("candidateName", "Someone Else"));

        intake(token(TENANT_A), json(changed))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("NOTIFICATION_IDEMPOTENCY_CONFLICT"));
        assertEquals(1, count());
        assertEquals(before, jdbcTemplate.queryForObject("select request_fingerprint from notifications", String.class));
        assertEquals("Test Candidate", jdbcTemplate.queryForObject(
                "select variables ->> 'candidateName' from notifications", String.class));
    }

    @Test
    void sameEventForAnotherRecipient_isANewNotification() throws Exception {
        intake(token(TENANT_A), json(body())).andExpect(status().isAccepted());
        Map<String, Object> other = body();
        ((Map<String, Object>) other.get("recipient")).put("id", "502");

        intake(token(TENANT_A), json(other)).andExpect(status().isAccepted());
        assertEquals(2, count());
    }

    // ============================================================ CONCURRENCY

    @Test
    void tenConcurrentIdenticalRequests_createExactlyOneRow_restAreReplays() throws Exception {
        String body = json(body());
        String token = token(TENANT_A);

        List<Integer> statuses = concurrently(10, i -> body, token);

        assertEquals(1, statuses.stream().filter(s -> s == 202).count(), statuses.toString());
        assertEquals(9, statuses.stream().filter(s -> s == 200).count(), statuses.toString());
        assertEquals(1, count());
    }

    @Test
    void tenConcurrentConflictingRequests_createExactlyOneRow_restAre409() throws Exception {
        String token = token(TENANT_A);

        List<Integer> statuses = concurrently(10, i -> {
            Map<String, Object> body = body();
            body.put("variables", Map.of("candidateName", "Variant " + i));
            return json(body);
        }, token);

        assertEquals(1, statuses.stream().filter(s -> s == 202).count(), statuses.toString());
        assertEquals(9, statuses.stream().filter(s -> s == 409).count(), statuses.toString());
        assertEquals(1, count());
    }

    // ================================================================ BINDING

    @Test
    void eventIdNotMatchingTheToken_is403_andNothingIsStored() throws Exception {
        Map<String, Object> body = body();
        body.put("eventId", UUID.randomUUID().toString());

        intake(token(TENANT_A), json(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SERVICE_TOKEN_BINDING_MISMATCH"));
        assertEquals(0, count());
    }

    @Test
    void sourceServiceNotMatchingTheToken_is403_andNothingIsStored() throws Exception {
        Map<String, Object> body = body();
        body.put("sourceService", "application-service");

        intake(token(TENANT_A), json(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SERVICE_TOKEN_BINDING_MISMATCH"));
        assertEquals(0, count());
    }

    @Test
    void bodyTenantId_isRejectedAsAnUnknownProperty() throws Exception {
        Map<String, Object> body = body();
        body.put("tenantId", TENANT_B);

        intake(token(TENANT_A), json(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value("Unknown property 'tenantId'"));
        assertEquals(0, count());
    }

    @Test
    void anyUnknownProperty_isRejected_atTopLevelAndNested() throws Exception {
        Map<String, Object> top = body();
        top.put("priority", "high");
        intake(token(TENANT_A), json(top)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("Unknown property 'priority'"));

        Map<String, Object> nested = body();
        ((Map<String, Object>) nested.get("recipient")).put("phone", "123");
        intake(token(TENANT_A), json(nested)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("Unknown property 'phone' in 'recipient'"));
    }

    // ============================================================= VALIDATION

    @Test
    void missingRecipient_is400() throws Exception {
        Map<String, Object> body = body();
        body.remove("recipient");

        expectValidationFailure(body, "recipient is required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-an-email", "a@", "@example.com", "two words@example.com"})
    void invalidEmail_is400(String email) throws Exception {
        Map<String, Object> body = body();
        ((Map<String, Object>) body.get("recipient")).put("email", email);

        expectValidationFailure(body, "recipient.email must be a valid email address");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "candidate", "SYSTEM"})
    void invalidRecipientType_is400(String type) throws Exception {
        Map<String, Object> body = body();
        ((Map<String, Object>) body.get("recipient")).put("type", type);

        expectValidationFailure(body, "Invalid value for 'recipient.type'");
    }

    @Test
    void recipientIdAndName_rules() throws Exception {
        Map<String, Object> blankId = body();
        ((Map<String, Object>) blankId.get("recipient")).put("id", "  ");
        intake(token(TENANT_A), json(blankId)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details", hasItem("recipient.id is required")));

        Map<String, Object> longId = body();
        ((Map<String, Object>) longId.get("recipient")).put("id", "x".repeat(101));
        expectValidationFailure(longId, "recipient.id must be at most 100 characters");

        Map<String, Object> blankName = body();
        ((Map<String, Object>) blankName.get("recipient")).put("name", "   ");
        expectValidationFailure(blankName, "recipient.name must not be blank");
    }

    @Test
    void nestedObjectVariable_is400() throws Exception {
        Map<String, Object> body = body();
        body.put("variables", Map.of("candidate", Map.of("name", "x")));

        expectValidationFailure(body, "variables.candidate must be a string, number or boolean");
    }

    @Test
    void arrayVariableValue_orArrayVariables_is400() throws Exception {
        Map<String, Object> arrayValue = body();
        arrayValue.put("variables", Map.of("names", List.of("a", "b")));
        expectValidationFailure(arrayValue, "variables.names must be a string, number or boolean");

        Map<String, Object> arrayVariables = body();
        arrayVariables.put("variables", List.of("a", "b"));
        expectValidationFailure(arrayVariables, "Invalid value for 'variables'");
    }

    @Test
    void nullVariableValue_is400() throws Exception {
        Map<String, Object> body = body();
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("candidateName", null);
        body.put("variables", variables);

        expectValidationFailure(body, "variables.candidateName must be a string, number or boolean");
    }

    @Test
    void moreThanFiftyVariables_is400() throws Exception {
        Map<String, Object> variables = new LinkedHashMap<>();
        for (int i = 0; i < 51; i++) {
            variables.put("v" + i, i);
        }
        Map<String, Object> body = body();
        body.put("variables", variables);

        expectValidationFailure(body, "variables may contain at most 50 keys");
    }

    @Test
    void overlongVariableValue_orKey_is400() throws Exception {
        Map<String, Object> longValue = body();
        longValue.put("variables", Map.of("note", "x".repeat(1001)));
        expectValidationFailure(longValue, "variables.note must be at most 1000 characters");

        Map<String, Object> longKey = body();
        longKey.put("variables", Map.of("k" + "x".repeat(100), "v"));
        intake(token(TENANT_A), json(longKey)).andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"candidateToken", "accessToken", "secretToken", "apiSecret", "clientsecret",
            "reviewUrl", "activationURL", "link", "reviewLink", "offerJti", "password"})
    void credentialLikeVariableKey_is400(String key) throws Exception {
        Map<String, Object> body = body();
        body.put("variables", Map.of(key, "secret-value-must-not-echo"));

        intake(token(TENANT_A), json(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0]").value(containsString("variables." + key + " is not allowed")))
                .andExpect(content().string(not(containsString("secret-value-must-not-echo"))));
        assertEquals(0, count());
    }

    @Test
    void secureLinkWithAUrlOrTokenField_is400() throws Exception {
        for (String field : List.of("url", "token", "jti", "secret")) {
            Map<String, Object> body = body();
            body.put("secureLinks", Map.of("review", Map.of(
                    "resolver", "offer-service", "linkRef", "opaque-reference-123", field, "x")));

            intake(token(TENANT_A), json(body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.details[0]").value("Unknown property '" + field + "' in 'secureLinks.review'"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://app.example.com/offers/review?token=abc",
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln", "has space", "a/b", ""})
    void secureLinkRefHoldingAUrlOrTokenOrJunk_is400(String linkRef) throws Exception {
        Map<String, Object> body = body();
        body.put("secureLinks", Map.of("review", Map.of("resolver", "offer-service", "linkRef", linkRef)));

        intake(token(TENANT_A), json(body)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        assertEquals(0, count());
    }

    @Test
    void secureLinkResolverOtherThanTheCaller_is400() throws Exception {
        Map<String, Object> body = body();
        body.put("secureLinks", Map.of("review", Map.of("resolver", "auth-service", "linkRef", "ref-1")));

        expectValidationFailure(body, "secureLinks.review.resolver must be the calling service");
    }

    @Test
    void moreThanTenSecureLinks_is400() throws Exception {
        Map<String, Object> links = new LinkedHashMap<>();
        for (int i = 0; i < 11; i++) {
            links.put("link" + i, Map.of("resolver", "offer-service", "linkRef", "ref-" + i));
        }
        Map<String, Object> body = body();
        body.put("secureLinks", links);

        expectValidationFailure(body, "secureLinks may contain at most 10 links");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-10-07T09:15:30", "2026-10-07", "07/10/2026 09:15", "not-a-date"})
    void occurredAtWithoutOffsetOrMalformed_is400(String occurredAt) throws Exception {
        Map<String, Object> body = body();
        body.put("occurredAt", occurredAt);

        expectValidationFailure(body,
                "occurredAt must be an ISO-8601 timestamp with an offset, e.g. 2026-10-07T09:15:30+05:30");
    }

    @ParameterizedTest
    @ValueSource(strings = {"OFFER_ACCEPTED", "intake_test", "SOMETHING_ELSE"})
    void unsupportedNotificationType_is400(String type) throws Exception {
        Map<String, Object> body = body();
        body.put("notificationType", type);

        expectValidationFailure(body, "notificationType is not a supported notification type");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void nonPositiveTemplateVersion_is400(int version) throws Exception {
        Map<String, Object> body = body();
        body.put("templateVersion", version);

        expectValidationFailure(body, "templateVersion must be greater than 0");
    }

    @Test
    void invalidEventIdFormat_is400() throws Exception {
        Map<String, Object> body = body();
        body.put("eventId", "not-a-uuid");

        expectValidationFailure(body, "Invalid value for 'eventId'");
    }

    // ===================================================== MALFORMED REQUESTS

    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"eventId\": }", "not json at all", "{\"sourceService\": \"offer-service\""})
    void malformedJson_is400_notA401(String raw) throws Exception {
        intake(token(TENANT_A), raw)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_REQUEST_BODY"))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void emptyBody_is400() throws Exception {
        intake(token(TENANT_A), "").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_REQUEST_BODY"));
    }

    @Test
    void wrongContentType_is415_notA401() throws Exception {
        mockMvc.perform(post(PATH).header("Authorization", "Bearer " + token(TENANT_A))
                        .contentType(MediaType.TEXT_PLAIN).content(json(body())))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.error").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    // ===================================================== SECURITY REGRESSION

    @Test
    void noAuthorizationHeader_is401() throws Exception {
        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(json(body())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
        assertEquals(0, count());
    }

    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud"})
    void wrongIssuerOrAudience_is401(String claim) throws Exception {
        Map<String, Object> claims = claims(TENANT_A);
        claims.put(claim, "application-service");

        intake(sign(claims, OFFER_SERVICE_KEYS.getPrivate()), json(body())).andExpect(status().isUnauthorized());
        assertEquals(0, count());
    }

    @Test
    void wrongScope_is403() throws Exception {
        Map<String, Object> claims = claims(TENANT_A);
        claims.put("scope", "notification.notifications:read");

        intake(sign(claims, OFFER_SERVICE_KEYS.getPrivate()), json(body()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        assertEquals(0, count());
    }

    @Test
    void cookieTokenOnly_is401() throws Exception {
        mockMvc.perform(post(PATH).cookie(new Cookie("auth_access", token(TENANT_A)))
                        .contentType(MediaType.APPLICATION_JSON).content(json(body())))
                .andExpect(status().isUnauthorized());
        assertEquals(0, count());
    }

    @Test
    void offerPublicReviewToken_is401() throws Exception {
        String publicToken = Jwts.builder().claims(claims(TENANT_A))
                .signWith(Keys.hmacShaKeyFor("local-development-offer-public-token-secret-change-me"
                        .getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();

        intake(publicToken, json(body())).andExpect(status().isUnauthorized());
        assertEquals(0, count());
    }

    @Test
    void candidateActivationToken_is401() throws Exception {
        intake("q8xJ2m3N4bV5cX6zL7kJ8hG9fD0sA1pO2iU3yT4rE5w", json(body())).andExpect(status().isUnauthorized());
        assertEquals(0, count());
    }

    @Test
    void expiredToken_is401() throws Exception {
        Map<String, Object> claims = claims(TENANT_A);
        claims.put("iat", Date.from(Instant.now().minusSeconds(300)));
        claims.put("exp", Date.from(Instant.now().minusSeconds(120)));

        intake(sign(claims, OFFER_SERVICE_KEYS.getPrivate()), json(body())).andExpect(status().isUnauthorized());
    }

    // ================================================================= helpers

    /** A complete valid request for this test's event, as a mutable map. */
    private Map<String, Object> body() {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("type", "CANDIDATE");
        recipient.put("id", "501");
        recipient.put("email", "candidate@example.com");
        recipient.put("name", "Test Candidate");

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("candidateName", "Test Candidate");
        variables.put("attempt", 2);
        variables.put("urgent", true);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId.toString());
        body.put("sourceService", "offer-service");
        body.put("notificationType", TEST_TYPE);
        body.put("templateVersion", 2);
        body.put("recipient", recipient);
        body.put("variables", variables);
        body.put("secureLinks", Map.of("review", Map.of("resolver", "offer-service", "linkRef", "opaque-reference-123")));
        body.put("correlationId", "corr-123");
        body.put("occurredAt", "2026-10-07T09:15:30+05:30");
        return body;
    }

    private Map<String, Object> claims(String tenantId) {
        Map<String, Object> claims = validClaims(eventId);
        claims.put("tenantId", tenantId);
        return claims;
    }

    private String token(String tenantId) {
        return sign(claims(tenantId), OFFER_SERVICE_KEYS.getPrivate());
    }

    private String json(Object value) {
        return jsonMapper.writeValueAsString(value);
    }

    private ResultActions intake(String bearer, String body) throws Exception {
        return mockMvc.perform(post(PATH)
                .header("Authorization", "Bearer " + bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void expectValidationFailure(Map<String, Object> body, String detail) throws Exception {
        intake(token(TENANT_A), json(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.path").value(PATH))
                .andExpect(jsonPath("$.details", hasItem(detail)));
        assertEquals(0, count());
    }

    private UUID notificationId(ResultActions actions) throws Exception {
        return UUID.fromString(jsonMapper.readTree(actions.andReturn().getResponse().getContentAsString())
                .get("notificationId").asString());
    }

    private int count() {
        return jdbcTemplate.queryForObject("select count(*) from notifications", Integer.class);
    }

    private interface BodyFactory {
        String body(int index);
    }

    /** Fires {@code n} requests at once (released by one latch) and returns their HTTP statuses. */
    private List<Integer> concurrently(int n, BodyFactory bodies, String token) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String body = bodies.body(i);
                Callable<Integer> call = () -> {
                    ready.countDown();
                    go.await();
                    return intake(token, body).andReturn().getResponse().getStatus();
                };
                futures.add(pool.submit(call));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }
}
