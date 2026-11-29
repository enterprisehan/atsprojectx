package com.handigital.talenthiring.notificationservice.controller;

import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher;
import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher.Outcome;
import com.handigital.talenthiring.notificationservice.testsupport.FakeSmtpServer;
import com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CANDIDATE_ACTIVATION, Notification side, through the real context:
 *
 *   intake with an Auth service token (Auth's own key) → stored QUEUED with
 *   only the opaque reference → dispatch asks (a fake) Auth for the link with
 *   Notification's own service token, for the notification's tenant → renders
 *   the template → SMTP delivers it to the local FakeSmtpServer.
 *
 * Auth's real resolver is proven in auth-service; here Auth is a recording
 * HTTP stub, so this suite can check exactly what Notification sends it.
 */
@SpringBootTest(properties = {
        "notification.provider=smtp",
        "notification.smtp.host=127.0.0.1",
        "notification.smtp.auth=false",
        "notification.smtp.starttls=false",
        "notification.smtp.from=notifications@talent-hiring.test",
        "notification.smtp.connection-timeout=2s",
        "notification.smtp.timeout=2s",
        "notification.smtp.write-timeout=2s",
        "notification.secure-links.candidate-activation.allowed-hosts=careers.example.test",
        "auth-service.read-timeout=1s"
})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class CandidateActivationDeliveryIntegrationTest {

    private static final String TENANT = ServiceTokens.TENANT;
    private static final String EMAIL = "asha.rao@example.com";
    private static final String ACTIVATION_PREFIX = "https://careers.example.test/candidate/activate?token=";

    private static final KeyPair OFFER_KEYS = ServiceTokens.rsa(2048);
    private static final KeyPair AUTH_KEYS = ServiceTokens.rsa(2048);
    private static final KeyPair NOTIFICATION_KEYS = ServiceTokens.rsa(2048);

    private static final FakeSmtpServer SMTP = startSmtp();
    /** linkRef → [status, url]: how the fake Auth answers. */
    private static final Map<String, String[]> AUTH_ANSWERS = new ConcurrentHashMap<>();
    private static final List<Map<String, String>> AUTH_CALLS = new CopyOnWriteArrayList<>();
    private static final HttpServer FAKE_AUTH = startFakeAuth();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("test-support.downstream-stubs", () -> "true");
        registry.add("notification.smtp.port", SMTP::port);
        registry.add("offer-service.jwt.public-key", () -> ServiceTokens.publicKeyPem(OFFER_KEYS));
        registry.add("auth-service.service-token.public-key", () -> ServiceTokens.publicKeyPem(AUTH_KEYS));
        registry.add("auth-service.base-url", () -> "http://127.0.0.1:" + FAKE_AUTH.getAddress().getPort());
        registry.add("notification-service.service-token.private-key", () -> privateKeyPem(NOTIFICATION_KEYS));
    }

    @AfterAll
    static void stop() throws IOException {
        SMTP.close();
        FAKE_AUTH.stop(0);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JsonMapper json;
    @Autowired private NotificationDispatcher dispatcher;

    @BeforeEach
    void reset() {
        SMTP.reset();
        AUTH_ANSWERS.clear();
        AUTH_CALLS.clear();
        jdbc.update("delete from delivery_attempts");
        jdbc.update("delete from notifications");
    }

    // ------------------------------------------------------------- delivery

    @Test
    void activationEmail_isDeliveredWithTheResolvedLink_andNothingSensitiveIsStoredOrLogged(CapturedOutput output)
            throws Exception {
        String rawToken = randomToken();
        String link = ACTIVATION_PREFIX + rawToken;
        UUID eventId = UUID.randomUUID();
        AUTH_ANSWERS.put("cact-0123456789abcdef0123456789abcdef", new String[]{"200", link});

        UUID notificationId = accepted(intake(eventId, body(eventId, "cact-0123456789abcdef0123456789abcdef"),
                authToken(eventId, TENANT)));

        // Stored with only display data and the opaque reference.
        Map<String, Object> row = jdbc.queryForMap("select * from notifications where id = ?", notificationId);
        assertEquals("CANDIDATE_ACTIVATION", row.get("notification_type"));
        assertEquals("auth-service", row.get("source_service"));
        assertEquals(TENANT, row.get("tenant_id"));
        assertEquals("QUEUED", row.get("status"));

        NotificationDispatcher.DispatchResult result = dispatcher.dispatch(TENANT, notificationId);
        assertEquals(Outcome.SENT, result.outcome(), lastAttemptError(notificationId));

        // Auth was asked once, with Notification's own service token, for this tenant and reference.
        assertEquals(1, AUTH_CALLS.size());
        Map<String, String> call = AUTH_CALLS.getFirst();
        assertEquals("/internal/v1/candidate-activation-links/resolve", call.get("path"));
        assertEquals(Map.of("linkRef", "cact-0123456789abcdef0123456789abcdef"), json.readValue(call.get("body"), Map.class));
        Claims claims = Jwts.parser().verifyWith(NOTIFICATION_KEYS.getPublic()).build()
                .parseSignedClaims(call.get("authorization").substring("Bearer ".length())).getPayload();
        assertEquals("notification-service", claims.getIssuer());
        assertEquals("notification-service", claims.getSubject());
        assertTrue(claims.getAudience().contains("auth-service"));
        assertEquals("service", claims.get("type", String.class));
        assertEquals("auth.candidate-activation-links:resolve", claims.get("scope", String.class));
        assertEquals(TENANT, claims.get("tenantId", String.class), "tenant must come from the stored notification");

        // The email.
        assertEquals(1, SMTP.received().size());
        MimeMessage message = SMTP.received().getFirst().parse();
        assertEquals("Activate your candidate account", message.getSubject());
        assertEquals(EMAIL, message.getAllRecipients()[0].toString());
        String text = String.valueOf(message.getContent());
        assertTrue(text.contains("Hello Asha Rao,"), text);
        assertTrue(text.contains(link), "activation link must be in the email");
        assertTrue(text.contains("This activation link expires in 48 hours."), text);
        assertTrue(text.contains("contact the hiring team handling your application"), text);

        // Nothing stored anywhere holds the token or the link.
        List<String> stored = jdbc.queryForList(
                "select concat_ws('|', variables::text, secure_links::text, correlation_id) from notifications", String.class);
        stored.addAll(jdbc.queryForList(
                "select concat_ws('|', error_code, error_message, provider_message_id) from delivery_attempts", String.class));
        for (String value : stored) {
            assertFalse(value.contains(rawToken), "raw token stored: " + value);
            assertFalse(value.contains("://"), "URL stored: " + value);
        }
        assertFalse(output.getAll().contains(rawToken), "raw token logged");
        assertFalse(output.getAll().contains(link), "activation URL logged");
    }

    @Test
    void expiredOrSupersededReference_isNotSent_failsPermanently_andIsNeverRetried(CapturedOutput output)
            throws Exception {
        UUID eventId = UUID.randomUUID();
        AUTH_ANSWERS.put("cact-ffffffffffffffffffffffffffffffff", new String[]{"404", null});
        UUID notificationId = accepted(intake(eventId, body(eventId, "cact-ffffffffffffffffffffffffffffffff"),
                authToken(eventId, TENANT)));

        assertEquals(Outcome.FAILED, dispatcher.dispatch(TENANT, notificationId).outcome());

        assertTrue(SMTP.received().isEmpty(), "no email without a valid link");
        Map<String, Object> attempt = jdbc.queryForMap("select * from delivery_attempts where notification_id = ?",
                notificationId);
        assertEquals("PERMANENT_FAILURE", attempt.get("status"));
        assertEquals("SECURE_LINK_LINK_NOT_AVAILABLE", attempt.get("error_code"));
        assertFalse(String.valueOf(attempt.get("error_message")).contains("cact-"), "reference echoed");
        assertEquals("FAILED", notificationStatus(notificationId));

        // A link Auth will never hand out is not asked for again.
        makeDue(notificationId);
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT, notificationId).outcome());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        assertEquals(1, AUTH_CALLS.size());
        assertFalse(output.getAll().contains("cact-ffffffffffffffffffffffffffffffff"), "reference logged");
    }

    @Test
    void auth5xx_isRetried_andTheRetryDeliversExactlyOneEmail_withNothingSensitiveStoredOrLogged(
            CapturedOutput output) throws Exception {
        String linkRef = "cact-cccccccccccccccccccccccccccccccc";
        String rawToken = randomToken();
        String link = ACTIVATION_PREFIX + rawToken;
        UUID eventId = UUID.randomUUID();
        AUTH_ANSWERS.put(linkRef, new String[]{"503", null});
        UUID notificationId = accepted(intake(eventId, body(eventId, linkRef), authToken(eventId, TENANT)));

        assertEquals(Outcome.RETRY_SCHEDULED, dispatcher.dispatch(TENANT, notificationId).outcome());
        assertTrue(SMTP.received().isEmpty());
        assertEquals("QUEUED", notificationStatus(notificationId));
        assertEquals(List.of("RETRYABLE_FAILURE SECURE_LINK_LINK_NOT_RESOLVED"), attemptSummaries(notificationId));

        // Auth recovers; once the backoff has passed, the retry delivers.
        AUTH_ANSWERS.put(linkRef, new String[]{"200", link});
        makeDue(notificationId);
        NotificationDispatcher.DispatchResult retry = dispatcher.dispatchNext();

        assertEquals(Outcome.SENT, retry.outcome(), lastAttemptError(notificationId));
        assertEquals(2, retry.attemptNumber());
        assertEquals(2, AUTH_CALLS.size());
        assertEquals(1, SMTP.received().size(), "exactly one email");
        assertTrue(String.valueOf(SMTP.received().getFirst().parse().getContent()).contains(link));
        assertEquals(List.of("RETRYABLE_FAILURE SECURE_LINK_LINK_NOT_RESOLVED", "SUCCEEDED"),
                attemptSummaries(notificationId));
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        assertEquals(1, SMTP.received().size());

        List<String> stored = jdbc.queryForList(
                "select concat_ws('|', variables::text, secure_links::text, correlation_id) from notifications", String.class);
        stored.addAll(jdbc.queryForList(
                "select concat_ws('|', error_code, error_message, provider_message_id) from delivery_attempts", String.class));
        for (String value : stored) {
            assertFalse(value.contains(rawToken), "raw token stored: " + value);
            assertFalse(value.contains("://"), "URL stored: " + value);
        }
        assertFalse(output.getAll().contains(rawToken), "raw token logged");
        assertFalse(output.getAll().contains(link), "activation URL logged");
    }

    @Test
    void authTimeout_isRetried() throws Exception {
        String linkRef = "cact-dddddddddddddddddddddddddddddddd";
        UUID eventId = UUID.randomUUID();
        AUTH_ANSWERS.put(linkRef, new String[]{"slow", null});
        UUID notificationId = accepted(intake(eventId, body(eventId, linkRef), authToken(eventId, TENANT)));

        assertEquals(Outcome.RETRY_SCHEDULED, dispatcher.dispatch(TENANT, notificationId).outcome());

        assertTrue(SMTP.received().isEmpty());
        assertEquals("QUEUED", notificationStatus(notificationId));
        assertEquals(List.of("RETRYABLE_FAILURE SECURE_LINK_LINK_NOT_RESOLVED"), attemptSummaries(notificationId));
        assertFalse(lastAttemptError(notificationId).contains("cact-"), lastAttemptError(notificationId));
    }

    @Test
    void authConnectionDropped_isRetried() throws Exception {
        String linkRef = "cact-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee";
        UUID eventId = UUID.randomUUID();
        AUTH_ANSWERS.put(linkRef, new String[]{"drop", null});
        UUID notificationId = accepted(intake(eventId, body(eventId, linkRef), authToken(eventId, TENANT)));

        assertEquals(Outcome.RETRY_SCHEDULED, dispatcher.dispatch(TENANT, notificationId).outcome());

        assertTrue(SMTP.received().isEmpty());
        assertEquals("QUEUED", notificationStatus(notificationId));
        assertEquals(List.of("RETRYABLE_FAILURE SECURE_LINK_LINK_NOT_RESOLVED"), attemptSummaries(notificationId));
    }

    @Test
    void resolvedLinkOutsideThePolicy_isRefused_andNotSent() throws Exception {
        for (String bad : List.of(
                "https://phish.example/candidate/activate?token=" + randomToken(),
                "http://careers.example.test/candidate/activate?token=" + randomToken(),
                "https://careers.example.test/offers/review?token=" + randomToken(),
                "https://careers.example.test/candidate/activate?token=short")) {
            reset();
            UUID eventId = UUID.randomUUID();
            AUTH_ANSWERS.put("cact-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", new String[]{"200", bad});
            UUID id = accepted(intake(eventId, body(eventId, "cact-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
                    authToken(eventId, TENANT)));

            assertEquals(Outcome.FAILED, dispatcher.dispatch(TENANT, id).outcome());
            assertTrue(SMTP.received().isEmpty());
            assertEquals("SECURE_LINK_RESOLVED_URL_REJECTED", jdbc.queryForObject(
                    "select error_code from delivery_attempts where notification_id = ?", String.class, id));
        }
    }

    // --------------------------------------------------------------- intake

    @Test
    void producerAndContract_areEnforcedAtIntake() throws Exception {
        UUID eventId = UUID.randomUUID();
        String linkRef = "cact-0123456789abcdef0123456789abcdef";

        // Offer Service may not send it, even with a perfectly shaped body.
        Map<String, Object> asOffer = body(eventId, linkRef);
        asOffer.put("sourceService", "offer-service");
        asOffer.put("secureLinks", Map.of("activation", Map.of("resolver", "offer-service", "linkRef", linkRef)));
        intake(eventId, asOffer, offerToken(eventId)).andExpect(status().isBadRequest());

        // Auth may not send an Offer review link.
        Map<String, Object> offerType = body(eventId, linkRef);
        offerType.put("notificationType", "OFFER_REVIEW_LINK");
        intake(eventId, offerType, authToken(eventId, TENANT)).andExpect(status().isBadRequest());

        // The link must be a secure link resolved by the caller, never a variable.
        for (String key : List.of("activationLink", "activationUrl", "token", "activationToken")) {
            Map<String, Object> body = body(eventId, linkRef);
            ((Map<String, Object>) body.get("variables")).put(key, ACTIVATION_PREFIX + randomToken());
            intake(eventId, body, authToken(eventId, TENANT)).andExpect(status().isBadRequest());
        }
        Map<String, Object> noLink = body(eventId, linkRef);
        noLink.remove("secureLinks");
        intake(eventId, noLink, authToken(eventId, TENANT)).andExpect(status().isBadRequest());

        Map<String, Object> foreignResolver = body(eventId, linkRef);
        foreignResolver.put("secureLinks", Map.of("activation", Map.of("resolver", "offer-service", "linkRef", linkRef)));
        intake(eventId, foreignResolver, authToken(eventId, TENANT)).andExpect(status().isBadRequest());

        Map<String, Object> extraLink = body(eventId, linkRef);
        extraLink.put("secureLinks", Map.of(
                "activation", Map.of("resolver", "auth-service", "linkRef", linkRef),
                "review", Map.of("resolver", "auth-service", "linkRef", linkRef)));
        intake(eventId, extraLink, authToken(eventId, TENANT)).andExpect(status().isBadRequest());

        // A raw URL or JWT can't hide in a display variable either.
        for (String value : List.of(ACTIVATION_PREFIX + randomToken(),
                "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0x.c2lnbmF0dXJlLXZhbHVl")) {
            Map<String, Object> body = body(eventId, linkRef);
            ((Map<String, Object>) body.get("variables")).put("candidateName", value);
            intake(eventId, body, authToken(eventId, TENANT)).andExpect(status().isBadRequest());
        }

        // Required variables: missing, blank, extra.
        Map<String, Object> missing = body(eventId, linkRef);
        ((Map<String, Object>) missing.get("variables")).remove("activationExpiry");
        intake(eventId, missing, authToken(eventId, TENANT)).andExpect(status().isBadRequest());
        Map<String, Object> blank = body(eventId, linkRef);
        ((Map<String, Object>) blank.get("variables")).put("candidateName", " ");
        intake(eventId, blank, authToken(eventId, TENANT)).andExpect(status().isBadRequest());
        Map<String, Object> extra = body(eventId, linkRef);
        ((Map<String, Object>) extra.get("variables")).put("jobTitle", "Engineer");
        intake(eventId, extra, authToken(eventId, TENANT)).andExpect(status().isBadRequest());

        // Recipient must be the candidate.
        Map<String, Object> staffRecipient = body(eventId, linkRef);
        ((Map<String, Object>) staffRecipient.get("recipient")).put("type", "USER");
        intake(eventId, staffRecipient, authToken(eventId, TENANT)).andExpect(result ->
                assertEquals(400, result.getResponse().getStatus()));

        assertEquals(0, jdbc.queryForObject("select count(*) from notifications", Integer.class));
    }

    @Test
    void onlyAuthsOwnServiceKeyAuthenticatesAuthTokens() throws Exception {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> body = body(eventId, "cact-0123456789abcdef0123456789abcdef");

        // auth-service claims signed with Offer's key, or with Notification's own key: 401.
        intake(eventId, body, sign(authClaims(eventId, TENANT), OFFER_KEYS.getPrivate())).andExpect(status().isUnauthorized());
        intake(eventId, body, sign(authClaims(eventId, TENANT), NOTIFICATION_KEYS.getPrivate()))
                .andExpect(status().isUnauthorized());
        // offer-service claims signed with Auth's key: 401.
        intake(eventId, body, sign(ServiceTokens.validClaims(eventId), AUTH_KEYS.getPrivate()))
                .andExpect(status().isUnauthorized());

        intake(eventId, body, authToken(eventId, TENANT)).andExpect(status().isAccepted());
        // Replay of the same event is idempotent: still exactly one notification.
        intake(eventId, body, authToken(eventId, TENANT)).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("select count(*) from notifications", Integer.class));
    }

    @Test
    void tenantComesOnlyFromTheServiceToken() throws Exception {
        UUID eventId = UUID.randomUUID();
        AUTH_ANSWERS.put("cact-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", new String[]{"200", ACTIVATION_PREFIX + randomToken()});
        Map<String, Object> withTenant = body(eventId, "cact-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
        withTenant.put("tenantId", "tenant-z");
        intake(eventId, withTenant, authToken(eventId, "tenant-b")).andExpect(status().isBadRequest());

        UUID id = accepted(intake(eventId, body(eventId, "cact-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"),
                authToken(eventId, "tenant-b")));
        assertEquals("tenant-b", jdbc.queryForObject("select tenant_id from notifications where id = ?", String.class, id));
        // Another tenant cannot dispatch it, and the resolver is asked for the stored tenant.
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT, id).outcome());
        dispatcher.dispatch("tenant-b", id);
        Claims claims = Jwts.parser().verifyWith(NOTIFICATION_KEYS.getPublic()).build()
                .parseSignedClaims(AUTH_CALLS.getFirst().get("authorization").substring(7)).getPayload();
        assertEquals("tenant-b", claims.get("tenantId", String.class));
    }

    // --------------------------------------------------------------- helpers

    private Map<String, Object> body(UUID eventId, String linkRef) {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("type", "CANDIDATE");
        recipient.put("id", "701");
        recipient.put("email", EMAIL);
        recipient.put("name", "Asha Rao");
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("candidateName", "Asha Rao");
        variables.put("activationExpiry", "48 hours");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId.toString());
        body.put("sourceService", "auth-service");
        body.put("notificationType", "CANDIDATE_ACTIVATION");
        body.put("recipient", recipient);
        body.put("variables", variables);
        body.put("secureLinks", Map.of("activation", Map.of("resolver", "auth-service", "linkRef", linkRef)));
        body.put("correlationId", "candidate-account-42");
        body.put("occurredAt", "2026-10-07T09:15:30+05:30");
        return body;
    }

    private ResultActions intake(UUID eventId, Map<String, Object> body, String token) throws Exception {
        return mockMvc.perform(post("/internal/v1/notifications")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private UUID accepted(ResultActions result) throws Exception {
        String response = result.andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(String.valueOf(json.readValue(response, Map.class).get("notificationId")));
    }

    private String notificationStatus(UUID notificationId) {
        return jdbc.queryForObject("select status from notifications where id = ?", String.class, notificationId);
    }

    private List<String> attemptSummaries(UUID notificationId) {
        return jdbc.queryForList("select concat_ws(' ', status, error_code) from delivery_attempts "
                + "where notification_id = ? order by attempt_number", String.class, notificationId);
    }

    /** As if the retry's backoff had elapsed. */
    private void makeDue(UUID notificationId) {
        jdbc.update("update notifications set next_attempt_at = now() - interval '1 second' where id = ?", notificationId);
    }

    private String lastAttemptError(UUID notificationId) {
        return jdbc.queryForList("select concat_ws(' ', status, error_code, error_message) from delivery_attempts "
                + "where notification_id = ?", String.class, notificationId).toString();
    }

    private static Map<String, Object> authClaims(UUID eventId, String tenantId) {
        Map<String, Object> claims = ServiceTokens.validClaims(eventId);
        claims.put("iss", "auth-service");
        claims.put("sub", "auth-service");
        claims.put("tenantId", tenantId);
        return claims;
    }

    private static String authToken(UUID eventId, String tenantId) {
        return sign(authClaims(eventId, tenantId), AUTH_KEYS.getPrivate());
    }

    private static String offerToken(UUID eventId) {
        return sign(ServiceTokens.validClaims(eventId), OFFER_KEYS.getPrivate());
    }

    private static String sign(Map<String, Object> claims, PrivateKey key) {
        return ServiceTokens.sign(claims, key);
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String privateKeyPem(KeyPair keyPair) {
        return "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keyPair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
    }

    private static FakeSmtpServer startSmtp() {
        try {
            return new FakeSmtpServer();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static HttpServer startFakeAuth() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                AUTH_CALLS.add(Map.of("path", exchange.getRequestURI().getPath(),
                        "authorization", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")),
                        "body", body));
                String[] answer = AUTH_ANSWERS.entrySet().stream()
                        .filter(entry -> body.contains(entry.getKey()))
                        .map(Map.Entry::getValue).findFirst().orElse(new String[]{"404", null});
                if ("drop".equals(answer[0])) {
                    // Connection closed with no response at all.
                    exchange.close();
                    return;
                }
                if ("slow".equals(answer[0])) {
                    // Longer than auth-service.read-timeout below.
                    try {
                        Thread.sleep(2_500);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    exchange.close();
                    return;
                }
                int status = Integer.parseInt(answer[0]);
                byte[] response = (status == 200
                        ? "{\"url\":\"" + answer[1] + "\"}"
                        : "{\"error\":\"LINK_NOT_AVAILABLE\"}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
