package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.client.NotificationDeliveryResult.Kind;
import com.handigital.talenthiring.offerservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import com.handigital.talenthiring.offerservice.security.ServiceTokenIssuer;
import com.handigital.talenthiring.offerservice.testsupport.FakeNotificationService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * NotificationServiceClient against a local fake Notification Service: the
 * exact HTTP request it sends, and how every response is classified.
 */
class NotificationServiceClientTest {

    private static final KeyPair OFFER_KEYS = rsa();
    private static final String TENANT = "tenant-a";
    private static final String LINK_REF = "ofr-0123456789abcdef0123456789abcdef";
    private static FakeNotificationService notification;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final ServiceTokenIssuer tokenIssuer = new ServiceTokenIssuer(
            new ServiceTokenSigningKey(OFFER_KEYS.getPrivate()), "offer-service-1", Duration.ofSeconds(60));
    private final UUID eventId = UUID.randomUUID();

    @BeforeAll
    static void startFake() throws Exception {
        notification = new FakeNotificationService();
    }

    @AfterAll
    static void stopFake() {
        notification.close();
    }

    @BeforeEach
    void reset() {
        notification.reset();
    }

    // ================================================================ REQUEST

    @Test
    void sendsExactlyTheStoredIntakeBody_withOnlyAServiceToken() throws Exception {
        String payload = payload(eventId, LINK_REF);

        assertEquals(Kind.DELIVERED, client(notification.baseUrl(), Duration.ofSeconds(5)).deliver(event(payload)).kind());

        FakeNotificationService.Received request = notification.received().getFirst();
        assertEquals("POST", request.method());
        assertEquals("/internal/v1/notifications", request.path());
        assertTrue(request.header("Content-Type").startsWith("application/json"));
        assertEquals(payload, request.body(), "the stored payload is sent byte for byte");
        assertNull(request.header("X-Tenant-Id"), "no tenant header is sent");
        assertNull(request.header("Cookie"));

        JsonNode body = jsonMapper.readTree(request.body());
        assertNull(body.get("tenantId"));
        assertNull(body.get("offerId"));
        assertEquals(LINK_REF, body.at("/secureLinks/review/linkRef").asString());

        String authorization = request.header("Authorization");
        assertTrue(authorization.startsWith("Bearer "));
        Jws<Claims> token = Jwts.parser()
                .sig().clear().add(Jwts.SIG.RS256).and()
                .verifyWith(OFFER_KEYS.getPublic())
                .requireIssuer("offer-service").requireSubject("offer-service").requireAudience("notification-service")
                .build().parseSignedClaims(authorization.substring(7));
        Claims claims = token.getPayload();
        assertEquals("service", claims.get("type", String.class));
        assertEquals("notification.notifications:write", claims.get("scope", String.class));
        assertEquals(TENANT, claims.get("tenantId", String.class));
        assertEquals(eventId.toString(), claims.get("eventId", String.class), "token eventId == body eventId");
        assertEquals(body.get("eventId").asString(), claims.get("eventId", String.class));
        assertNotNull(claims.getId());
        assertNull(claims.get("applicationId"));
    }

    // ============================================================== RESPONSES

    @ParameterizedTest
    @ValueSource(ints = {202, 200})
    void acceptedOrAlreadyAccepted_isDelivered(int status) {
        notification.respond(status, "{\"status\":\"ALREADY_ACCEPTED\"}");

        assertEquals(Kind.DELIVERED, deliver().kind());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 409, 415})
    void unfixableRefusals_arePermanent(int status) {
        notification.respond(status, "{\"error\":\"NOTIFICATION_IDEMPOTENCY_CONFLICT\",\"message\":\"secret detail a@b.c\"}");

        NotificationDeliveryResult result = deliver();

        assertEquals(Kind.PERMANENT, result.kind());
        assertEquals("HTTP " + status + " NOTIFICATION_IDEMPOTENCY_CONFLICT", result.safeError());
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403})
    void authFailures_areRetriedUnderBackoff_neverMarkedDelivered(int status) {
        notification.respond(status, "{\"error\":\"AUTH_ERROR\",\"message\":\"x\"}");

        NotificationDeliveryResult result = deliver();

        assertEquals(Kind.RETRY, result.kind());
        assertTrue(result.safeError().startsWith("HTTP " + status), result.safeError());
        assertTrue(result.safeError().contains("service-token authentication/authorization failure"));
        if (status == 403) {
            // HttpURLConnection does not always expose a 401 body, so its error code is best effort.
            assertTrue(result.safeError().startsWith("HTTP 403 AUTH_ERROR"), result.safeError());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503})
    void serverErrors_areRetried(int status) {
        notification.respond(status, "<html>stack trace with secrets</html>");

        NotificationDeliveryResult result = deliver();

        assertEquals(Kind.RETRY, result.kind());
        assertEquals("HTTP " + status, result.safeError(), "nothing from the body is kept");
    }

    @Test
    void unexpected2xx_isRetried_notDelivered() {
        notification.respond(201, "{}");

        assertEquals(Kind.RETRY, deliver().kind());
    }

    @Test
    void timeout_isRetried() {
        notification.delay(1500);

        NotificationDeliveryResult result = client(notification.baseUrl(), Duration.ofMillis(300)).deliver(event(payload(eventId, LINK_REF)));

        assertEquals(Kind.RETRY, result.kind());
        assertTrue(result.safeError().startsWith("unreachable or timed out"), result.safeError());
    }

    @Test
    void connectionRefused_isRetried() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }

        NotificationDeliveryResult result = client("http://127.0.0.1:" + closedPort, Duration.ofSeconds(2))
                .deliver(event(payload(eventId, LINK_REF)));

        assertEquals(Kind.RETRY, result.kind());
        assertTrue(result.safeError().startsWith("unreachable or timed out"), result.safeError());
    }

    // ===================================================== PAYLOAD INTEGRITY

    @Test
    void storedPayloadThatDoesNotMatchItsRow_isNeverSent() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJvZmZlciJ9.c2lnbmF0dXJl";
        for (String corrupt : new String[]{
                payload(UUID.randomUUID(), LINK_REF),                                   // eventId of another event
                payload(eventId, "ofr-ffffffffffffffffffffffffffffffff"),                // another linkRef
                payload(eventId, LINK_REF).replace("{\"eventId\"", "{\"tenantId\":\"tenant-b\",\"eventId\""),
                payload(eventId, LINK_REF).replace("Backend Engineer", "https://evil.example/x"),
                payload(eventId, LINK_REF).replace("Backend Engineer", jwt),
                "not json"}) {
            NotificationDeliveryResult result = client(notification.baseUrl(), Duration.ofSeconds(5)).deliver(event(corrupt));
            assertEquals(Kind.PERMANENT, result.kind(), corrupt);
            assertFalse(result.safeError().contains("evil.example"));
            assertFalse(result.safeError().contains("eyJ"));
        }
        assertTrue(notification.received().isEmpty(), "nothing was sent");
    }

    // ================================================================ helpers

    private NotificationDeliveryResult deliver() {
        return client(notification.baseUrl(), Duration.ofSeconds(5)).deliver(event(payload(eventId, LINK_REF)));
    }

    private NotificationServiceClient client(String baseUrl, Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(readTimeout);
        return new NotificationServiceClient(RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build(),
                tokenIssuer, jsonMapper);
    }

    private ClaimedNotificationEvent event(String payload) {
        return new ClaimedNotificationEvent(eventId, TENANT, UUID.randomUUID(), "OFFER_REVIEW_LINK", LINK_REF, payload, 0);
    }

    /** The 10B payload shape, as Postgres jsonb returns it. */
    static String payload(UUID eventId, String linkRef) {
        return """
                {"eventId": "%s", "recipient": {"id": "501", "name": "Asha Candidate", "type": "CANDIDATE", \
                "email": "asha.candidate@example.com"}, "variables": {"jobTitle": "Backend Engineer", \
                "candidateName": "Asha Candidate", "offerExpiresAt": "20 October 2030, 6:30 PM IST"}, \
                "occurredAt": "2026-10-07T09:15:30.123+05:30", "secureLinks": {"review": {"linkRef": "%s", \
                "resolver": "offer-service"}}, "correlationId": "%s", "sourceService": "offer-service", \
                "notificationType": "OFFER_REVIEW_LINK"}""".formatted(eventId, linkRef, UUID.randomUUID());
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
