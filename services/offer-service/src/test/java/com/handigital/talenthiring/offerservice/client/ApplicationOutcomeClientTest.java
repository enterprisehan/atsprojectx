package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.client.OutcomeDeliveryResult.Kind;
import com.handigital.talenthiring.offerservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import com.handigital.talenthiring.offerservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.offerservice.security.ServiceTokenIssuer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * The relay's HTTP client against MockRestServiceServer (nothing leaves the
 * JVM, except the two tests that point at local sockets for real I/O errors).
 */
class ApplicationOutcomeClientTest {

    private static final String BASE = "http://application-service.test";
    private static final KeyPair KEYS = generateRsa();
    private static final String CALLER_STAFF_JWT = "caller.staff.jwt";
    private static final String CANDIDATE_PUBLIC_TOKEN = "candidate.public.token";

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final ServiceTokenIssuer issuer =
            new ServiceTokenIssuer(new ServiceTokenSigningKey(KEYS.getPrivate()), "offer-service-1", Duration.ofSeconds(60));

    private final UUID eventId = UUID.randomUUID();
    private final UUID offerId = UUID.randomUUID();
    private final UUID applicationId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private MockRestServiceServer server;
    private ApplicationOutcomeClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ApplicationOutcomeClient(builder.build(), issuer, jsonMapper);
        // A user request is bound to this thread, carrying a staff cookie and a
        // Bearer token: the client must ignore both.
        MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.setCookies(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, CALLER_STAFF_JWT));
        inbound.addHeader("Authorization", "Bearer " + CALLER_STAFF_JWT);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private String url() {
        return BASE + "/internal/v1/applications/" + applicationId + "/offer-outcome";
    }

    /** As PostgreSQL returns jsonb text: canonical key order and spacing. */
    private String payload() {
        return ("{\"jobId\": \"%s\", \"reason\": null, \"eventId\": \"%s\", \"offerId\": \"%s\", \"outcome\": \"ACCEPTED\", "
                + "\"actorType\": \"CANDIDATE\", \"eventType\": \"OfferAccepted\", \"occurredAt\": \"2026-10-07T09:00:00.123456+05:30\", "
                + "\"candidateId\": 501, \"eventVersion\": 1, \"applicationId\": \"%s\"}")
                .formatted(jobId, eventId, offerId, applicationId);
    }

    private ClaimedOutboxEvent event(String payload) {
        return new ClaimedOutboxEvent(eventId, "tenant-a", offerId, applicationId, "OfferAccepted", payload, 0);
    }

    // ===================================================== RATE-CARD EVENTS (Batch 3)

    private ClaimedOutboxEvent rateCardEvent(String eventType) {
        String payload = ("{\"jobId\": \"%s\", \"eventId\": \"%s\", \"offerId\": \"%s\", \"actorType\": \"STAFF\", "
                + "\"eventType\": \"%s\", \"cardVersion\": 1, \"occurredAt\": \"2026-10-30T09:00:00+05:30\", "
                + "\"rateCardId\": \"%s\", \"candidateId\": 501, \"eventVersion\": 1, \"applicationId\": \"%s\"}")
                .formatted(jobId, eventId, offerId, eventType, UUID.randomUUID(), applicationId);
        return new ClaimedOutboxEvent(eventId, "tenant-a", offerId, applicationId, eventType, payload, 0);
    }

    private String hiringUrl() {
        return BASE + "/internal/v1/applications/" + applicationId + "/hiring-outcome";
    }

    private String scopeOf(String bearer) {
        return Jwts.parser().verifyWith(KEYS.getPublic()).build()
                .parseSignedClaims(bearer.substring(7)).getPayload().get("scope", String.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RateCardSent", "RateCardAccepted"})
    void rateCardEvents_goToHiringOutcome_withTheHiringScope(String eventType) {
        AtomicReference<String> authorization = new AtomicReference<>();
        server.expect(requestTo(hiringUrl()))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(ApplicationOutcomeClient.CORRELATION_HEADER, eventId.toString()))
                .andExpect(request -> authorization.set(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)))
                .andRespond(withSuccess("{\"applied\":true,\"alreadyApplied\":false,\"applicationStatus\":\"RATE_CARD_SENT\"}",
                        MediaType.APPLICATION_JSON));

        assertEquals(Kind.DELIVERED, client.deliver(rateCardEvent(eventType)).kind());
        server.verify();
        assertEquals(ServiceTokenIssuer.HIRING_OUTCOME_SCOPE, scopeOf(authorization.get()));
    }

    @Test
    void offerEvents_stayOnOfferOutcome_withTheOfferScope() {
        AtomicReference<String> authorization = new AtomicReference<>();
        server.expect(requestTo(url()))
                .andExpect(request -> authorization.set(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)))
                .andRespond(withSuccess("{\"applied\":true,\"alreadyApplied\":false,\"applicationStatus\":\"OFFER_ACCEPTED\"}",
                        MediaType.APPLICATION_JSON));

        assertEquals(Kind.DELIVERED, client.deliver(event(payload())).kind());
        server.verify();
        assertEquals(ServiceTokenIssuer.OFFER_OUTCOME_SCOPE, scopeOf(authorization.get()));
    }

    @Test
    void rateCardNotSent_409_isRetried_notDiscarded() {
        server.expect(requestTo(hiringUrl())).andRespond(withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"RATE_CARD_NOT_SENT\",\"message\":\"x\"}"));

        OutcomeDeliveryResult result = client.deliver(rateCardEvent("RateCardAccepted"));
        assertEquals(Kind.RETRY, result.kind());
        assertEquals("HTTP 409 RATE_CARD_NOT_SENT", result.safeError());
    }

    @ParameterizedTest
    @ValueSource(strings = {"HIRING_OUTCOME_CONFLICT", "EVENT_ID_CONFLICT", "APPLICATION_NOT_IN_RATE_CARD_STAGE"})
    void otherHiringOutcome409s_stayPermanent(String code) {
        server.expect(requestTo(hiringUrl())).andRespond(withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"" + code + "\",\"message\":\"x\"}"));

        assertEquals(Kind.PERMANENT, client.deliver(rateCardEvent("RateCardSent")).kind());
    }

    @Test
    void theRetryableCodeOnTheOfferPath_isStillPermanent() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"RATE_CARD_NOT_SENT\",\"message\":\"x\"}"));

        assertEquals(Kind.PERMANENT, client.deliver(event(payload())).kind());
    }

    // ============================================================ THE REQUEST

    @Test
    void sendsTheStoredPayloadUnchanged_withAFreshServiceToken_andTheCorrelationId() {
        AtomicReference<String> authorization = new AtomicReference<>();
        server.expect(requestTo(url()))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(ApplicationOutcomeClient.CORRELATION_HEADER, eventId.toString()))
                .andExpect(header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(content().string(payload()))
                .andExpect(headerDoesNotExist(HttpHeaders.COOKIE))
                .andExpect(request -> authorization.set(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION)))
                .andRespond(withSuccess("{\"applied\":true,\"alreadyApplied\":false,\"applicationStatus\":\"OFFER_ACCEPTED\"}",
                        MediaType.APPLICATION_JSON));

        assertEquals(Kind.DELIVERED, client.deliver(event(payload())).kind());
        server.verify();

        String bearer = authorization.get();
        assertTrue(bearer.startsWith("Bearer "));
        String token = bearer.substring(7);
        assertNotEquals(CALLER_STAFF_JWT, token, "the caller's JWT is never forwarded");
        assertNotEquals(CANDIDATE_PUBLIC_TOKEN, token);
        Claims claims = Jwts.parser().verifyWith(KEYS.getPublic()).build().parseSignedClaims(token).getPayload();
        assertEquals("tenant-a", claims.get("tenantId", String.class));
        assertEquals(applicationId.toString(), claims.get("applicationId", String.class));
        assertEquals(eventId.toString(), claims.get("eventId", String.class));
        assertEquals("service", claims.get("type", String.class));
    }

    @Test
    void aCorruptOrMismatchedPayload_isPermanent_andNothingIsSent() {
        server.expect(never(), requestTo(url()));

        assertEquals(Kind.PERMANENT, client.deliver(event("{not json")).kind());
        assertEquals(Kind.PERMANENT, client.deliver(event(payload().replace(eventId.toString(), UUID.randomUUID().toString()))).kind());
        assertEquals(Kind.PERMANENT, client.deliver(event(payload().replace(applicationId.toString(), UUID.randomUUID().toString()))).kind());
        server.verify();
    }

    // ================================================================ SUCCESS

    @Test
    void alreadyApplied_isDelivered() {
        server.expect(requestTo(url())).andRespond(withSuccess(
                "{\"applied\":false,\"alreadyApplied\":true,\"applicationStatus\":\"OFFER_ACCEPTED\"}", MediaType.APPLICATION_JSON));

        assertEquals(Kind.DELIVERED, client.deliver(event(payload())).kind());
    }

    @Test
    void a2xxWithoutAppliedOrAlreadyApplied_isRetried() {
        server.expect(requestTo(url())).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        OutcomeDeliveryResult result = client.deliver(event(payload()));
        assertEquals(Kind.RETRY, result.kind());
        assertEquals("unexpected 2xx response body", result.safeError());
    }

    // ============================================================ RETRY / FAIL

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 401, 403})
    void serverErrorsAndAuthRefusals_areRetried(int status) {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"status\":" + status + ",\"error\":\"AUTH_ERROR\",\"message\":\"Bearer " + CALLER_STAFF_JWT + "\"}"));

        OutcomeDeliveryResult result = client.deliver(event(payload()));
        assertEquals(Kind.RETRY, result.kind());
        assertEquals("HTTP " + status + " AUTH_ERROR", result.safeError());
        assertFalse(result.safeError().contains(CALLER_STAFF_JWT), "no body text beyond the error code is kept");
    }

    @ParameterizedTest
    @ValueSource(strings = {"400:VALIDATION_FAILED", "404:Not Found", "409:OUTCOME_CONFLICT", "409:APPLICATION_NOT_IN_OFFER_STAGE"})
    void badRequestNotFoundAndConflicts_arePermanent(String spec) {
        int status = Integer.parseInt(spec.split(":")[0]);
        String code = spec.split(":")[1];
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"status\":" + status + ",\"error\":\"" + code + "\",\"message\":\"details\"}"));

        OutcomeDeliveryResult result = client.deliver(event(payload()));
        assertEquals(Kind.PERMANENT, result.kind());
        // A malformed code ("Not Found") is dropped rather than copied.
        assertEquals(code.matches("[A-Z_]+") ? "HTTP " + status + " " + code : "HTTP " + status, result.safeError());
    }

    @Test
    void connectionRefused_isRetried() {
        ApplicationOutcomeClient unreachable = new ApplicationOutcomeClient(
                restClient("http://127.0.0.1:9"), issuer, jsonMapper);

        OutcomeDeliveryResult result = unreachable.deliver(event(payload()));
        assertEquals(Kind.RETRY, result.kind());
        assertTrue(result.safeError().startsWith("unreachable or timed out"), result.safeError());
    }

    @Test
    void readTimeout_isRetried() throws Exception {
        try (ServerSocket stalled = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            ApplicationOutcomeClient slow = new ApplicationOutcomeClient(
                    restClient("http://127.0.0.1:" + stalled.getLocalPort()), issuer, jsonMapper);

            OutcomeDeliveryResult result = slow.deliver(event(payload()));
            assertEquals(Kind.RETRY, result.kind());
            assertEquals("unreachable or timed out (SocketTimeoutException)", result.safeError());
        }
    }

    private static RestClient restClient(String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofMillis(300));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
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
