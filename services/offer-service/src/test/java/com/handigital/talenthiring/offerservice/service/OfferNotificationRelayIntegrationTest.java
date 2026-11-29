package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationOutcomeClient;
import com.handigital.talenthiring.offerservice.client.CandidateSummary;
import com.handigital.talenthiring.offerservice.client.NotificationServiceClient;
import com.handigital.talenthiring.offerservice.config.NotificationRelayProperties;
import com.handigital.talenthiring.offerservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.security.PublicOfferTokenService;
import com.handigital.talenthiring.offerservice.security.ServiceTokenIssuer;
import com.handigital.talenthiring.offerservice.testsupport.FakeNotificationService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Step 10C: offer_notification_outbox → Notification Service, end to end
 * against the real database and a local fake Notification Service. Events are
 * produced by the real 10B creation transaction. The relay is built here
 * around a client pointed at the fake; store, transactions, token issuer and
 * schedule settings are the application's own.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class OfferNotificationRelayIntegrationTest {

    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final String TENANT = "tenant-a";
    private static final String EMAIL = "asha.candidate@example.com";
    private static FakeNotificationService notification;

    @Autowired private OfferCreationTransaction creationTransaction;
    @Autowired private NotificationOutboxStore store;
    @Autowired private NotificationRelayProperties properties;
    @Autowired private ServiceTokenIssuer tokenIssuer;
    @Autowired private ServiceTokenSigningKey signingKey;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean private PublicOfferTokenService publicOfferTokenService;
    @MockitoSpyBean private ApplicationOutcomeClient applicationOutcomeClient;

    private OfferNotificationRelay relay;
    private OffsetDateTime now;

    @BeforeAll
    static void startFake() throws Exception {
        notification = new FakeNotificationService();
    }

    @AfterAll
    static void stopFake() {
        notification.close();
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("delete from offers");
        notification.reset();
        relay = relay(Duration.ofSeconds(3));
        now = OffsetDateTime.now(IST).plusSeconds(1);
    }

    // ============================================================= DELIVERED

    @Test
    void accepted202_marksTheEventDelivered_andItIsNeverSentAgain() {
        UUID eventId = queueEvent();

        assertEquals(new OfferNotificationRelay.RunSummary(1, 1, 0, 0), relay.runOnce(now));
        assertRow(eventId, "DELIVERED", 1);
        assertNotNull(jdbcTemplate.queryForObject("select delivered_at from offer_notification_outbox", Object.class));
        assertNull(jdbcTemplate.queryForObject("select last_error from offer_notification_outbox", String.class));

        assertEquals(0, relay.runOnce(now.plusDays(1)).claimed(), "a delivered event is not claimed again");
        assertEquals(1, notification.received().size());
    }

    @Test
    void alreadyAccepted200_isDeliveredToo() {
        UUID eventId = queueEvent();
        notification.respond(200, "{\"status\":\"ALREADY_ACCEPTED\"}");

        relay.runOnce(now);

        assertRow(eventId, "DELIVERED", 1);
    }

    // ============================================================== PERMANENT

    @Test
    void conflict409_andInvalid400_failPermanently_atOnce() {
        UUID conflict = queueEvent();
        notification.respond(409, "{\"error\":\"NOTIFICATION_IDEMPOTENCY_CONFLICT\"}");
        relay.runOnce(now);
        assertRow(conflict, "FAILED", 1);
        assertEquals("HTTP 409 NOTIFICATION_IDEMPOTENCY_CONFLICT", lastError(conflict));

        jdbcTemplate.update("delete from offers");
        UUID invalid = queueEvent();
        notification.respond(400, "{\"error\":\"VALIDATION_FAILED\",\"details\":[\"recipient.email ...\"]}");
        now = OffsetDateTime.now(IST).plusSeconds(1);
        relay.runOnce(now);
        assertRow(invalid, "FAILED", 1);
        assertEquals("HTTP 400 VALIDATION_FAILED", lastError(invalid));

        assertEquals(0, relay.runOnce(now.plusDays(2)).claimed(), "failed events are never retried");
    }

    // ================================================================= RETRY

    @Test
    void serverError_isRetriedOnTheBackoff_withTheSameEventLinkRefAndBody() throws Exception {
        UUID eventId = queueEvent();
        String linkRef = linkRef(eventId);
        String jtiBefore = offerJti();
        notification.respond(503, "{\"error\":\"SERVICE_UNAVAILABLE\"}");

        assertEquals(new OfferNotificationRelay.RunSummary(1, 0, 1, 0), relay.runOnce(now));
        assertRow(eventId, "PENDING", 1);
        OffsetDateTime nextAttempt = nextAttempt(eventId);
        assertTrue(nextAttempt.isAfter(now), "not due again immediately");
        assertTrue(Duration.between(now, nextAttempt).compareTo(properties.backoffAfter(1).plusSeconds(5)) <= 0);

        assertEquals(0, relay.runOnce(now.plusSeconds(1)).claimed(), "a future next_attempt_at is not sent");

        notification.respond(202, "{\"status\":\"ACCEPTED\"}");
        assertEquals(1, relay.runOnce(nextAttempt.plusSeconds(1)).delivered());
        assertRow(eventId, "DELIVERED", 2);

        List<FakeNotificationService.Received> requests = notification.received();
        assertEquals(2, requests.size());
        assertEquals(requests.get(0).body(), requests.get(1).body(), "identical body on retry");
        Claims first = claims(requests.get(0));
        Claims second = claims(requests.get(1));
        assertEquals(eventId.toString(), first.get("eventId", String.class));
        assertEquals(eventId.toString(), second.get("eventId", String.class));
        assertEquals(linkRef, jsonMapper.readTree(requests.get(1).body()).at("/secureLinks/review/linkRef").asString());
        assertNotEquals(first.getId(), second.getId(), "only the short-lived service token is fresh per request");

        // No review token was minted and the offer's review-link version did not move.
        verify(publicOfferTokenService, never()).issue(any(), any());
        assertEquals(jtiBefore, offerJti());
        assertEquals(linkRef, linkRef(eventId));
    }

    @Test
    void timeout_isRetried() {
        UUID eventId = queueEvent();
        relay = relay(Duration.ofMillis(300));
        notification.delay(1500);

        assertEquals(1, relay.runOnce(now).retrying());
        assertRow(eventId, "PENDING", 1);
        assertTrue(lastError(eventId).startsWith("unreachable or timed out"), lastError(eventId));
    }

    @Test
    void authFailures_areRetriedOnTheBoundedBackoff_neverInATightLoop() {
        UUID eventId = queueEvent();
        notification.respond(401, "{\"error\":\"AUTH_ERROR\"}");

        relay.runOnce(now);
        assertRow(eventId, "PENDING", 1);
        assertTrue(lastError(eventId).contains("service-token authentication/authorization failure"));
        for (int i = 0; i < 10; i++) {
            relay.runOnce(now.plusSeconds(1));
        }
        assertEquals(1, notification.received().size(), "not resent before its backoff elapses");

        notification.respond(403, "{\"error\":\"PERMISSION_DENIED\"}");
        relay.runOnce(nextAttempt(eventId).plusSeconds(1));
        assertRow(eventId, "PENDING", 2);
        // The store stamps results with the real clock (as the outcome relay does): measure from it.
        assertTrue(Duration.between(OffsetDateTime.now(IST), nextAttempt(eventId)).compareTo(properties.backoffAfter(1)) > 0,
                "the wait grows with the attempt count (2nd wait is " + properties.backoffAfter(2) + ")");
    }

    @Test
    void retryableFailures_stopAtMaxAttempts_asFailed() {
        UUID eventId = queueEvent();
        jdbcTemplate.update("update offer_notification_outbox set attempts = ? where id = ?",
                properties.maxAttempts() - 1, eventId);
        notification.respond(500, "{}");

        assertEquals(1, relay.runOnce(now).failed());
        assertRow(eventId, "FAILED", properties.maxAttempts());
        assertTrue(lastError(eventId).startsWith("gave up after " + properties.maxAttempts() + " attempts"));
    }

    // ============================================================ CONCURRENCY

    @Test
    void concurrentRelayWorkers_sendEveryEventExactlyOnce() throws Exception {
        Set<UUID> events = new HashSet<>();
        for (int i = 0; i < 6; i++) {
            events.add(queueEvent());
        }
        notification.delay(100);

        int workers = 4;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<OfferNotificationRelay.RunSummary>> runs = new ArrayList<>();
        try {
            for (int i = 0; i < workers; i++) {
                runs.add(pool.submit(() -> {
                    go.await();
                    return relay.runOnce(now);
                }));
            }
            go.countDown();
            int delivered = 0;
            for (Future<OfferNotificationRelay.RunSummary> run : runs) {
                delivered += run.get(60, TimeUnit.SECONDS).delivered();
            }
            assertEquals(6, delivered);
        } finally {
            pool.shutdownNow();
        }

        List<String> sentEventIds = new ArrayList<>();
        for (FakeNotificationService.Received request : notification.received()) {
            sentEventIds.add(jsonMapper.readTree(request.body()).get("eventId").asString());
        }
        assertEquals(6, sentEventIds.size(), "each event sent once");
        assertEquals(events.stream().map(UUID::toString).collect(java.util.stream.Collectors.toSet()), Set.copyOf(sentEventIds));
        assertEquals(List.of("DELIVERED"), jdbcTemplate.queryForList(
                "select distinct status from offer_notification_outbox", String.class));
    }

    @Test
    void aClaimedEvent_isInvisibleToOtherWorkersUntilItsClaimExpires() {
        UUID eventId = queueEvent();

        assertEquals(1, store.claimDue(now).size());
        assertEquals(0, store.claimDue(now).size(), "already claimed");
        assertEquals(1, store.claimDue(now.plus(properties.claimTimeout()).plusSeconds(1)).size(),
                "a dead worker's claim expires");
        assertRow(eventId, "PENDING", 0);
    }

    // ========================================================= SECURITY / LOGS

    @Test
    void theRequestCarriesOnlyTheOpaqueReference_andNothingSensitiveIsLogged(CapturedOutput output) throws Exception {
        UUID eventId = queueEvent();
        String linkRef = linkRef(eventId);
        notification.respond(409, "{\"error\":\"NOTIFICATION_IDEMPOTENCY_CONFLICT\",\"message\":\"response-body-detail\"}");

        relay.runOnce(now);

        FakeNotificationService.Received request = notification.received().getFirst();
        String body = request.body();
        for (String forbidden : List.of("://", "token=", "tenantId", "offerId", "applicationId", "jobId", "salary",
                "2400000", "employmentType", "FULL_TIME", "publicTokenJti", offerJti(), "PRIVATE KEY")) {
            assertFalse(body.contains(forbidden), "request body holds " + forbidden);
        }
        String serviceToken = request.header("Authorization").substring(7);
        assertFalse(body.contains("eyJ"), "no JWT — neither a review token nor any other — in the body");
        assertEquals(TENANT, claims(request).get("tenantId", String.class), "tenant only in the token");
        assertEquals(Map.of("review", Map.of("resolver", "offer-service", "linkRef", linkRef)),
                jsonMapper.readValue(body, Map.class).get("secureLinks"));

        String logs = output.getAll();
        assertFalse(logs.contains(serviceToken), "service token logged");
        assertFalse(logs.contains("eyJ"), "a JWT was logged");
        assertFalse(logs.contains(EMAIL), "email logged");
        assertFalse(logs.contains(linkRef), "link reference logged");
        assertFalse(logs.contains("response-body-detail"), "response body logged");
        assertTrue(logs.contains("Offer notification FAILED (needs attention): eventId=" + eventId));
    }

    @Test
    void theOutcomeRelayToApplicationService_isNotInvolved() {
        queueEvent();

        relay.runOnce(now);

        verify(applicationOutcomeClient, never()).deliver(any());
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from offer_outbox", Integer.class));
    }

    // ================================================================ helpers

    private OfferNotificationRelay relay(Duration readTimeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(readTimeout);
        RestClient restClient = RestClient.builder().baseUrl(notification.baseUrl()).requestFactory(factory).build();
        return new OfferNotificationRelay(store, new NotificationServiceClient(restClient, tokenIssuer, jsonMapper),
                properties, Duration.ofSeconds(2), readTimeout);
    }

    /** One OFFER_REVIEW_LINK event, produced by the real Step 10B creation transaction. */
    private UUID queueEvent() {
        UUID applicationId = UUID.randomUUID();
        Offer offer = new Offer(TENANT, applicationId, 501, UUID.randomUUID(), 20, "hr.user", "Asha Candidate",
                "Backend Engineer", EmploymentType.FULL_TIME, new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(OffsetDateTime.of(2030, 10, 20, 18, 30, 0, 0, IST));
        Offer saved = creationTransaction.persist(offer, new CandidateSummary(501, TENANT, "Asha Candidate", EMAIL));
        return jdbcTemplate.queryForObject("select id from offer_notification_outbox where offer_id = ?",
                UUID.class, saved.getId());
    }

    private void assertRow(UUID eventId, String status, int attempts) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "select status, attempts from offer_notification_outbox where id = ?", eventId);
        assertEquals(status, row.get("status"));
        assertEquals(attempts, row.get("attempts"));
    }

    private String lastError(UUID eventId) {
        return jdbcTemplate.queryForObject("select last_error from offer_notification_outbox where id = ?", String.class, eventId);
    }

    private OffsetDateTime nextAttempt(UUID eventId) {
        return jdbcTemplate.queryForObject("select next_attempt_at from offer_notification_outbox where id = ?",
                OffsetDateTime.class, eventId);
    }

    private String linkRef(UUID eventId) {
        return jdbcTemplate.queryForObject("select link_ref from offer_notification_outbox where id = ?", String.class, eventId);
    }

    private String offerJti() {
        return jdbcTemplate.queryForObject("select public_token_jti from offers limit 1", String.class);
    }

    /** Verifies the service token with the public half of Offer's own signing key. */
    private Claims claims(FakeNotificationService.Received request) throws Exception {
        RSAPrivateCrtKey privateKey = (RSAPrivateCrtKey) signingKey.key();
        PublicKey publicKey = KeyFactory.getInstance("RSA")
                .generatePublic(new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
        return Jwts.parser()
                .sig().clear().add(Jwts.SIG.RS256).and()
                .verifyWith(publicKey)
                .requireIssuer("offer-service").requireSubject("offer-service").requireAudience("notification-service")
                .build().parseSignedClaims(request.header("Authorization").substring(7)).getPayload();
    }
}
