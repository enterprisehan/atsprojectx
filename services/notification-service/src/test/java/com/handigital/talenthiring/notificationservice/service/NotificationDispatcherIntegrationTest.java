package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.config.DispatchRetryProperties;
import com.handigital.talenthiring.notificationservice.entity.DeliveryAttempt;
import com.handigital.talenthiring.notificationservice.entity.DeliveryAttemptStatus;
import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import com.handigital.talenthiring.notificationservice.provider.ChannelProvider;
import com.handigital.talenthiring.notificationservice.provider.DeliveryRequest;
import com.handigital.talenthiring.notificationservice.provider.LoggingProvider;
import com.handigital.talenthiring.notificationservice.provider.ProviderResult;
import com.handigital.talenthiring.notificationservice.repository.DeliveryAttemptRepository;
import com.handigital.talenthiring.notificationservice.repository.NotificationRepository;
import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher.DispatchResult;
import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * The dispatcher end to end against Testcontainers PostgreSQL 17: real claims,
 * real transactions, real unique keys. The configured provider is the real
 * LoggingProvider, wrapped in a Mockito spy so tests can count calls and
 * substitute failure results. Not @Transactional — claims must really commit
 * for the concurrency tests — so both tables are emptied before each test.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class NotificationDispatcherIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String EMAIL = "asha.candidate@example.com";
    private static final String NAME = "Asha Candidate";
    private static final String VARIABLE_VALUE = "variable-value-must-not-be-logged";

    @MockitoSpyBean
    private ChannelProvider provider;

    @Autowired
    private NotificationDispatcher dispatcher;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private DeliveryAttemptRepository attemptRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DispatchRetryProperties retryProperties;

    @BeforeEach
    void emptyTables() {
        jdbcTemplate.update("delete from delivery_attempts");
        jdbcTemplate.update("delete from notifications");
    }

    // ================================================================ SUCCESS

    @Test
    void firstDispatch_succeeds_attempt1Succeeded_notificationSent() {
        Notification notification = queued(TENANT_A);

        DispatchResult result = dispatcher.dispatch(TENANT_A, notification.getId());

        assertEquals(Outcome.SENT, result.outcome());
        assertEquals(1, result.attemptNumber());
        assertEquals(DeliveryAttemptStatus.SUCCEEDED, result.attemptStatus());
        assertEquals("SENT", status(notification.getId()));

        DeliveryAttempt attempt = onlyAttempt(TENANT_A, notification.getId());
        assertEquals(1, attempt.getAttemptNumber());
        assertEquals(DeliveryAttemptStatus.SUCCEEDED, attempt.getStatus());
        assertEquals("logging", attempt.getProvider());
        assertEquals("logging-" + notification.getId(), attempt.getProviderMessageId());
        assertNull(attempt.getErrorCode());
        assertNull(attempt.getErrorMessage());
        assertNotNull(attempt.getCompletedAt());
        assertEquals(TENANT_A, attempt.getTenantId());
        verify(provider, times(1)).deliver(any());
    }

    @Test
    void theConfiguredProvider_isTheRealLoggingProvider() {
        assertEquals(LoggingProvider.NAME, provider.name());
        assertInstanceOf(LoggingProvider.class, provider);
    }

    @Test
    void providerReceivesAProviderNeutralRequestBuiltFromTheStoredNotification() {
        Notification notification = queued(TENANT_A);
        ArgumentCaptor<DeliveryRequest> captor = ArgumentCaptor.forClass(DeliveryRequest.class);

        dispatcher.dispatch(TENANT_A, notification.getId());

        verify(provider).deliver(captor.capture());
        DeliveryRequest request = captor.getValue();
        assertEquals(notification.getId(), request.notificationId());
        assertEquals("INTAKE_TEST", request.notificationType());
        assertEquals(RecipientType.CANDIDATE, request.recipientType());
        assertEquals("501", request.recipientId());
        assertEquals(EMAIL, request.recipientEmail());
        assertEquals(NAME, request.recipientName());
        assertEquals(2, request.templateVersion());
        assertEquals(Map.of("candidateName", VARIABLE_VALUE, "attempt", 2, "urgent", true), request.variables());
        assertThrows(UnsupportedOperationException.class, () -> request.variables().put("x", "y"));
        assertNull(request.content(), "no template engine yet: content is not rendered");
    }

    // =============================================================== FAILURES

    @Test
    void retryableResult_requeuesTheNotification_dueAfterTheFirstBackoff() {
        doReturn(ProviderResult.retryableFailure("logging", "Temporarily unavailable")).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);
        OffsetDateTime before = OffsetDateTime.now();

        DispatchResult result = dispatcher.dispatch(TENANT_A, notification.getId());

        OffsetDateTime after = OffsetDateTime.now();
        assertEquals(Outcome.RETRY_SCHEDULED, result.outcome());
        assertEquals(DeliveryAttemptStatus.RETRYABLE_FAILURE, result.attemptStatus());
        DeliveryAttempt attempt = onlyAttempt(TENANT_A, notification.getId());
        assertEquals(DeliveryAttemptStatus.RETRYABLE_FAILURE, attempt.getStatus());
        assertEquals("PROVIDER_RETRYABLE", attempt.getErrorCode());
        assertEquals("Temporarily unavailable", attempt.getErrorMessage());
        assertNull(attempt.getProviderMessageId());
        assertNotNull(attempt.getCompletedAt());
        assertEquals("QUEUED", status(notification.getId()));
        assertNextAttemptBetween(notification.getId(), before.plusSeconds(5), after.plusSeconds(5));
    }

    @Test
    void retry_isNotClaimedBeforeItIsDue_andIsClaimedAfter_withTheNextAttemptNumber() {
        doReturn(ProviderResult.retryableFailure("logging", "Busy")).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);
        dispatcher.dispatch(TENANT_A, notification.getId());

        // Not due yet: neither a targeted dispatch nor the next-in-line claim takes it.
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT_A, notification.getId()).outcome());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        verify(provider, times(1)).deliver(any());
        assertEquals("QUEUED", status(notification.getId()));

        makeDue(notification.getId());
        doReturn(ProviderResult.success("logging", "logging-second")).when(provider).deliver(any());
        DispatchResult second = dispatcher.dispatchNext();

        assertEquals(Outcome.SENT, second.outcome());
        assertEquals(notification.getId(), second.notificationId());
        assertEquals(2, second.attemptNumber());
        assertEquals(List.of(DeliveryAttemptStatus.RETRYABLE_FAILURE, DeliveryAttemptStatus.SUCCEEDED),
                attemptStatuses(TENANT_A, notification.getId()));
        assertEquals("SENT", status(notification.getId()));
        verify(provider, times(2)).deliver(any());
    }

    @Test
    void backoff_followsTheRelaySchedule_5s_30s_2m_10m_thenHourly() {
        doReturn(ProviderResult.retryableFailure("logging", "Busy")).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);
        List<Duration> expected = List.of(Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofMinutes(2),
                Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofHours(1));

        for (int i = 0; i < expected.size(); i++) {
            makeDue(notification.getId());
            OffsetDateTime before = OffsetDateTime.now();
            DispatchResult result = dispatcher.dispatch(TENANT_A, notification.getId());
            OffsetDateTime after = OffsetDateTime.now();

            assertEquals(Outcome.RETRY_SCHEDULED, result.outcome());
            assertEquals(i + 1, result.attemptNumber());
            assertNextAttemptBetween(notification.getId(), before.plus(expected.get(i)), after.plus(expected.get(i)));
        }
    }

    @Test
    void maxAttempts_endsFailed_andNothingRetriesItAgain(CapturedOutput output) {
        doReturn(ProviderResult.retryableFailure("logging", "Busy")).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);
        int maxAttempts = retryProperties.maxAttempts();

        for (int attempt = 1; attempt < maxAttempts; attempt++) {
            makeDue(notification.getId());
            assertEquals(Outcome.RETRY_SCHEDULED, dispatcher.dispatch(TENANT_A, notification.getId()).outcome());
        }
        makeDue(notification.getId());
        DispatchResult last = dispatcher.dispatch(TENANT_A, notification.getId());

        assertEquals(Outcome.FAILED, last.outcome());
        assertEquals(maxAttempts, last.attemptNumber());
        assertEquals(DeliveryAttemptStatus.RETRYABLE_FAILURE, last.attemptStatus());
        assertEquals("FAILED", status(notification.getId()));
        assertEquals(maxAttempts, attemptCount(notification.getId()));
        assertTrue(output.getAll().contains("Notification " + notification.getId() + " attempt " + maxAttempts
                + " via provider=logging: FAILED (needs attention): no attempts left"));

        // Final: even with its next_attempt_at in the past, it is never claimed again.
        makeDue(notification.getId());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT_A, notification.getId()).outcome());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        verify(provider, times(maxAttempts)).deliver(any());
    }

    @Test
    void retryPolicy_isTheConfiguredRelaySchedule() {
        assertEquals(28, retryProperties.maxAttempts());
        assertEquals(List.of(Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofMinutes(2),
                Duration.ofMinutes(10), Duration.ofHours(1)), retryProperties.backoff());
        assertEquals(Duration.ofMinutes(5), retryProperties.claimTimeout());
    }

    @Test
    void permanentResult_attemptPermanent_notificationFailed() {
        doReturn(ProviderResult.permanentFailure("logging", "Recipient rejected")).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);

        DispatchResult result = dispatcher.dispatch(TENANT_A, notification.getId());

        assertEquals(Outcome.FAILED, result.outcome());
        DeliveryAttempt attempt = onlyAttempt(TENANT_A, notification.getId());
        assertEquals(DeliveryAttemptStatus.PERMANENT_FAILURE, attempt.getStatus());
        assertEquals("PROVIDER_PERMANENT", attempt.getErrorCode());
        assertEquals("Recipient rejected", attempt.getErrorMessage());
        assertNotNull(attempt.getCompletedAt());
        assertEquals("FAILED", status(notification.getId()));

        // Failed at once, on the first attempt: never retried.
        makeDue(notification.getId());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT_A, notification.getId()).outcome());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        verify(provider, times(1)).deliver(any());
    }

    @Test
    void providerException_isRecordedSafely_neverLeaks_andNeverStrandsTheClaim(CapturedOutput output) {
        doThrow(new IllegalStateException("token=eyJsecret recipient " + EMAIL)).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);

        DispatchResult result = assertDoesNotThrow(() -> dispatcher.dispatch(TENANT_A, notification.getId()));

        assertEquals(Outcome.RETRY_SCHEDULED, result.outcome());
        DeliveryAttempt attempt = onlyAttempt(TENANT_A, notification.getId());
        assertEquals(DeliveryAttemptStatus.RETRYABLE_FAILURE, attempt.getStatus());
        assertEquals("PROVIDER_EXCEPTION", attempt.getErrorCode());
        assertEquals("Provider threw IllegalStateException", attempt.getErrorMessage());
        assertEquals("QUEUED", status(notification.getId()), "never left PROCESSING");
        assertFalse(output.getAll().contains("eyJsecret"));
        assertFalse(output.getAll().contains(EMAIL));
    }

    @Test
    void providerReturningNoResult_isARetryableFailure() {
        doReturn(null).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);

        assertEquals(Outcome.RETRY_SCHEDULED, dispatcher.dispatch(TENANT_A, notification.getId()).outcome());
        DeliveryAttempt attempt = onlyAttempt(TENANT_A, notification.getId());
        assertEquals(DeliveryAttemptStatus.RETRYABLE_FAILURE, attempt.getStatus());
        assertEquals("PROVIDER_EXCEPTION", attempt.getErrorCode());
        assertEquals("QUEUED", status(notification.getId()));
    }

    @Test
    void storedErrorMessage_isSanitized_acrossRetries(CapturedOutput output) {
        String rawToken = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
        String link = "https://careers.example.test/candidate/activate?token=" + rawToken;
        String jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJlLXZhbHVl";
        doReturn(ProviderResult.retryableFailure("logging",
                "relay said " + link + " auth Bearer " + jwt + " raw " + rawToken + " password=hunter2"))
                .when(provider).deliver(any());
        Notification notification = queued(TENANT_A);

        dispatcher.dispatch(TENANT_A, notification.getId());
        makeDue(notification.getId());
        dispatcher.dispatch(TENANT_A, notification.getId());

        List<String> stored = jdbcTemplate.queryForList(
                "select error_message from delivery_attempts where notification_id = ?", String.class, notification.getId());
        assertEquals(2, stored.size());
        for (String message : stored) {
            assertTrue(message.startsWith("relay said [redacted]"), message);
            for (String secret : List.of(rawToken, link, "://", jwt, "eyJ", "hunter2")) {
                assertFalse(message.contains(secret), "stored '" + secret + "' in: " + message);
            }
        }
        for (String secret : List.of(rawToken, link, jwt, "hunter2")) {
            assertFalse(output.getAll().contains(secret), "logged '" + secret + "'");
        }
    }

    // ===================================================== EXPIRED CLAIMS

    @Test
    void processingRowYoungerThanTheClaimTimeout_isNotReclaimed() {
        Notification notification = crashedWhileProcessing(TENANT_A, Duration.ofMinutes(4));

        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT_A, notification.getId()).outcome());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        verify(provider, never()).deliver(any());
        assertEquals("PROCESSING", status(notification.getId()));
        assertEquals(List.of(DeliveryAttemptStatus.STARTED), attemptStatuses(TENANT_A, notification.getId()));
    }

    @Test
    void processingRowOlderThanTheClaimTimeout_isReclaimed_andContinuesTheAttemptCount(CapturedOutput output) {
        Notification notification = crashedWhileProcessing(TENANT_A, Duration.ofMinutes(6));

        DispatchResult result = dispatcher.dispatchNext();

        assertEquals(Outcome.SENT, result.outcome());
        assertEquals(notification.getId(), result.notificationId());
        assertEquals(2, result.attemptNumber(), "attempts continue; never reset");
        List<DeliveryAttempt> attempts = attemptRepository
                .findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(TENANT_A, notification.getId());
        assertEquals(DeliveryAttemptStatus.RETRYABLE_FAILURE, attempts.get(0).getStatus());
        assertEquals("CLAIM_EXPIRED", attempts.get(0).getErrorCode());
        assertNotNull(attempts.get(0).getCompletedAt());
        assertEquals(DeliveryAttemptStatus.SUCCEEDED, attempts.get(1).getStatus());
        assertEquals("SENT", status(notification.getId()));
        verify(provider, times(1)).deliver(any());
        assertTrue(output.getAll().contains("Notification " + notification.getId()
                + " attempt 1 abandoned (claim expired); notification reclaimed"));
    }

    @Test
    void targetedDispatch_alsoReclaimsAnExpiredClaim() {
        Notification notification = crashedWhileProcessing(TENANT_A, Duration.ofMinutes(6));

        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT_B, notification.getId()).outcome());
        DispatchResult result = dispatcher.dispatch(TENANT_A, notification.getId());

        assertEquals(Outcome.SENT, result.outcome());
        assertEquals(2, result.attemptNumber());
    }

    @Test
    void expiredClaim_withNoAttemptsLeft_endsFailedWithoutAnotherAttempt() {
        Notification notification = queued(TENANT_A);
        int maxAttempts = retryProperties.maxAttempts();
        for (int number = 1; number < maxAttempts; number++) {
            DeliveryAttempt done = DeliveryAttempt.started(TENANT_A, notification.getId(), number, "logging",
                    OffsetDateTime.now());
            done.complete(DeliveryAttemptStatus.RETRYABLE_FAILURE, null, "PROVIDER_RETRYABLE", "Busy",
                    OffsetDateTime.now());
            attemptRepository.saveAndFlush(done);
        }
        attemptRepository.saveAndFlush(DeliveryAttempt.started(TENANT_A, notification.getId(), maxAttempts,
                "logging", OffsetDateTime.now()));
        jdbcTemplate.update("update notifications set status = 'PROCESSING', updated_at = now() - interval '6 minutes' "
                + "where id = ?", notification.getId());

        DispatchResult result = dispatcher.dispatchNext();

        assertEquals(Outcome.FAILED, result.outcome());
        assertEquals("FAILED", status(notification.getId()));
        assertEquals(maxAttempts, attemptCount(notification.getId()), "no attempt beyond max-attempts");
        assertEquals("CLAIM_EXPIRED", jdbcTemplate.queryForObject(
                "select error_code from delivery_attempts where notification_id = ? and attempt_number = ?",
                String.class, notification.getId(), maxAttempts));
        verify(provider, never()).deliver(any());
    }

    @Test
    void concurrentClaimsOfAnExpiredClaim_reclaimItExactlyOnce() throws Exception {
        Notification notification = crashedWhileProcessing(TENANT_A, Duration.ofMinutes(6));

        List<DispatchResult> results = concurrently(8, dispatcher::dispatchNext);
        results.addAll(concurrently(8, () -> dispatcher.dispatch(TENANT_A, notification.getId())));

        assertEquals(1, results.stream().filter(r -> r.outcome() == Outcome.SENT).count(), results.toString());
        assertEquals(15, results.stream().filter(r -> r.outcome() == Outcome.NOT_CLAIMED).count(), results.toString());
        verify(provider, times(1)).deliver(any());
        assertEquals(2, attemptCount(notification.getId()));
        assertEquals("SENT", status(notification.getId()));
    }

    @Test
    void lateResultOfAnExpiredClaim_isNotApplied_overTheDispatcherThatTookItOver() {
        Notification notification = queued(TENANT_A);
        AtomicBoolean firstCall = new AtomicBoolean(true);
        List<DispatchResult> takeover = new ArrayList<>();
        doAnswer(invocation -> {
            if (firstCall.getAndSet(false)) {
                // While this (slow) dispatcher is still delivering, its claim expires and another takes over.
                jdbcTemplate.update("update notifications set updated_at = now() - interval '6 minutes' where id = ?",
                        notification.getId());
                takeover.add(dispatcher.dispatchNext());
            }
            return invocation.callRealMethod();
        }).when(provider).deliver(any());

        DispatchResult late = dispatcher.dispatch(TENANT_A, notification.getId());

        assertEquals(Outcome.CLAIM_EXPIRED, late.outcome());
        assertEquals(1, late.attemptNumber());
        assertEquals(Outcome.SENT, takeover.getFirst().outcome());
        assertEquals(2, takeover.getFirst().attemptNumber());
        List<DeliveryAttempt> attempts = attemptRepository
                .findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(TENANT_A, notification.getId());
        assertEquals("CLAIM_EXPIRED", attempts.get(0).getErrorCode(), "the late result did not overwrite it");
        assertEquals(DeliveryAttemptStatus.SUCCEEDED, attempts.get(1).getStatus());
        assertEquals("SENT", status(notification.getId()));
    }

    // ============================================================ SCHEDULER

    @Test
    void schedulerRun_deliversDueWork_skipsRetriesNotYetDue_andRecoversExpiredClaims() {
        Notification due = queued(TENANT_A);
        Notification notYetDue = queued(TENANT_A);
        jdbcTemplate.update("update notifications set next_attempt_at = now() + interval '1 hour' where id = ?",
                notYetDue.getId());
        Notification expired = crashedWhileProcessing(TENANT_B, Duration.ofMinutes(6));
        Notification stillClaimed = crashedWhileProcessing(TENANT_B, Duration.ofMinutes(1));

        int dispatched = new DispatchScheduler(dispatcher, Duration.ofSeconds(5), 20).runOnce();

        assertEquals(2, dispatched);
        assertEquals("SENT", status(due.getId()));
        assertEquals("SENT", status(expired.getId()));
        assertEquals("QUEUED", status(notYetDue.getId()));
        assertEquals("PROCESSING", status(stillClaimed.getId()));
        verify(provider, times(2)).deliver(any());
    }

    @Test
    void schedulerRun_doesNotSpinOnAFailingNotification() {
        doReturn(ProviderResult.retryableFailure("logging", "Busy")).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);

        int dispatched = new DispatchScheduler(dispatcher, Duration.ofSeconds(5), 20).runOnce();

        assertEquals(1, dispatched, "re-queued for later, not retried within the run");
        assertEquals(1, attemptCount(notification.getId()));
        assertEquals("QUEUED", status(notification.getId()));
    }

    // ============================================================ IDEMPOTENCY

    @Test
    void alreadySent_isNotDeliveredAgain() {
        Notification notification = queued(TENANT_A);
        dispatcher.dispatch(TENANT_A, notification.getId());

        DispatchResult second = dispatcher.dispatch(TENANT_A, notification.getId());

        assertEquals(Outcome.NOT_CLAIMED, second.outcome());
        assertNull(second.attemptNumber());
        verify(provider, times(1)).deliver(any());
        assertEquals(1, attemptCount(notification.getId()));
        assertEquals("SENT", status(notification.getId()));
    }

    @Test
    void notificationAlreadyProcessing_isNotDelivered() {
        Notification notification = queued(TENANT_A);
        jdbcTemplate.update("update notifications set status = 'PROCESSING' where id = ?", notification.getId());

        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT_A, notification.getId()).outcome());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        verify(provider, never()).deliver(any());
        assertEquals(0, attemptCount(notification.getId()));
    }

    @Test
    void anotherTenantsNotification_cannotBeDispatched() {
        Notification notification = queued(TENANT_A);

        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT_B, notification.getId()).outcome());
        verify(provider, never()).deliver(any());
        assertEquals("QUEUED", status(notification.getId()));
    }

    @Test
    void unknownNotification_orEmptyQueue_isNotClaimed() {
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT_A, UUID.randomUUID()).outcome());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        verify(provider, never()).deliver(any());
    }

    // ============================================================= NUMBERING

    @Test
    void attemptNumbers_continueFromTheLatestAttempt() {
        doReturn(ProviderResult.retryableFailure("logging", "Busy")).when(provider).deliver(any());
        Notification notification = queued(TENANT_A);
        dispatcher.dispatch(TENANT_A, notification.getId());

        makeDue(notification.getId());
        doReturn(ProviderResult.success("logging", "logging-second")).when(provider).deliver(any());
        DispatchResult second = dispatcher.dispatch(TENANT_A, notification.getId());

        assertEquals(2, second.attemptNumber());
        assertEquals(List.of(1, 2), attemptRepository
                .findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(TENANT_A, notification.getId()).stream()
                .map(DeliveryAttempt::getAttemptNumber).toList());
        assertEquals("SENT", status(notification.getId()));
    }

    // =========================================================== DISPATCH NEXT

    @Test
    void dispatchNext_deliversTheOldestQueuedNotificationFirst() {
        Notification first = queued(TENANT_A);
        Notification second = queued(TENANT_B);
        // Two notifications saved back to back can share a created_at: the JVM clock may only
        // advance every ~0.5 ms (seen on Windows), and claimNext then falls back to its id
        // tiebreak, a random UUID. Make "first" unambiguously older, so this checks oldest-first
        // ordering rather than the clock's resolution.
        jdbcTemplate.update("update notifications set created_at = created_at - interval '1 second' where id = ?",
                first.getId());

        assertEquals(first.getId(), dispatcher.dispatchNext().notificationId());
        assertEquals(second.getId(), dispatcher.dispatchNext().notificationId());
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        assertEquals(TENANT_B, onlyAttempt(TENANT_B, second.getId()).getTenantId());
    }

    // ============================================================ CONCURRENCY

    @Test
    void concurrentDispatchesOfOneNotification_deliverItExactlyOnce() throws Exception {
        Notification notification = queued(TENANT_A);

        List<DispatchResult> results = concurrently(8, () -> dispatcher.dispatch(TENANT_A, notification.getId()));

        assertEquals(1, results.stream().filter(r -> r.outcome() == Outcome.SENT).count(), results.toString());
        assertEquals(7, results.stream().filter(r -> r.outcome() == Outcome.NOT_CLAIMED).count(), results.toString());
        verify(provider, times(1)).deliver(any());
        assertEquals(1, attemptCount(notification.getId()));
        assertEquals("SENT", status(notification.getId()));
    }

    @Test
    void concurrentDispatchNext_deliversEveryNotificationExactlyOnce() throws Exception {
        Set<UUID> ids = new java.util.HashSet<>();
        for (int i = 0; i < 6; i++) {
            ids.add(queued(i % 2 == 0 ? TENANT_A : TENANT_B).getId());
        }

        List<DispatchResult> results = concurrently(12, dispatcher::dispatchNext);

        List<UUID> sent = results.stream().filter(r -> r.outcome() == Outcome.SENT)
                .map(DispatchResult::notificationId).toList();
        assertEquals(6, sent.size(), results.toString());
        assertEquals(ids, Set.copyOf(sent), "each notification exactly once");
        verify(provider, times(6)).deliver(any());
        assertEquals(6, jdbcTemplate.queryForObject("select count(*) from delivery_attempts", Integer.class));
        assertEquals(0, jdbcTemplate.queryForObject("""
                select count(*) from (select notification_id from delivery_attempts
                group by notification_id, attempt_number having count(*) > 1) d""", Integer.class));
        assertEquals(List.of("SENT"), jdbcTemplate.queryForList(
                "select distinct status from notifications", String.class));
    }

    // ================================================================ LOGGING

    @Test
    void dispatchLogs_carryIdentifiersOnly(CapturedOutput output) {
        Notification notification = queued(TENANT_A);

        dispatcher.dispatch(TENANT_A, notification.getId());

        String logged = output.getAll();
        assertTrue(logged.contains("Notification " + notification.getId() + " attempt 1 via provider=logging: SENT"),
                logged);
        for (String sensitive : List.of(EMAIL, NAME, VARIABLE_VALUE, "opaque-reference-123", TENANT_A)) {
            assertFalse(logged.contains(sensitive), "log contains '" + sensitive + "'");
        }
    }

    // ================================================================ helpers

    private Notification queued(String tenantId) {
        return notificationRepository.saveAndFlush(new Notification(
                tenantId, "offer-service", UUID.randomUUID(), "INTAKE_TEST", 2,
                RecipientType.CANDIDATE, "501", EMAIL, NAME,
                "{\"attempt\":2,\"candidateName\":\"" + VARIABLE_VALUE + "\",\"urgent\":true}",
                "{\"review\":{\"linkRef\":\"opaque-reference-123\",\"resolver\":\"offer-service\"}}",
                "corr-1", OffsetDateTime.now(), "a".repeat(64)));
    }

    /**
     * The state a dispatcher leaves behind when it dies mid-attempt: PROCESSING,
     * claimed {@code age} ago, with its attempt 1 still STARTED.
     */
    private Notification crashedWhileProcessing(String tenantId, Duration age) {
        Notification notification = queued(tenantId);
        OffsetDateTime claimedAt = OffsetDateTime.now().minus(age);
        attemptRepository.saveAndFlush(DeliveryAttempt.started(tenantId, notification.getId(), 1, "logging", claimedAt));
        jdbcTemplate.update("update notifications set status = 'PROCESSING', updated_at = ? where id = ?",
                claimedAt, notification.getId());
        return notification;
    }

    /** Moves a scheduled retry's time into the past, as if its backoff had elapsed. */
    private void makeDue(UUID id) {
        jdbcTemplate.update("update notifications set next_attempt_at = now() - interval '1 second' where id = ?", id);
    }

    private void assertNextAttemptBetween(UUID id, OffsetDateTime earliest, OffsetDateTime latest) {
        OffsetDateTime next = jdbcTemplate.queryForObject(
                "select next_attempt_at from notifications where id = ?", OffsetDateTime.class, id);
        // Postgres keeps microseconds: compare against the bounds as they would be stored.
        assertFalse(next.isBefore(atStoredPrecision(earliest)), next + " before " + earliest);
        assertFalse(next.isAfter(atStoredPrecision(latest)), next + " after " + latest);
    }

    /** The driver binds timestamps rounded half-up to whole microseconds; rounding keeps the bounds ordered. */
    private static OffsetDateTime atStoredPrecision(OffsetDateTime time) {
        return time.plusNanos(500).truncatedTo(ChronoUnit.MICROS);
    }

    private List<DeliveryAttemptStatus> attemptStatuses(String tenantId, UUID notificationId) {
        return attemptRepository.findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(tenantId, notificationId)
                .stream().map(DeliveryAttempt::getStatus).toList();
    }

    private String status(UUID id) {
        return jdbcTemplate.queryForObject("select status from notifications where id = ?", String.class, id);
    }

    private DeliveryAttempt onlyAttempt(String tenantId, UUID notificationId) {
        List<DeliveryAttempt> attempts =
                attemptRepository.findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(tenantId, notificationId);
        assertEquals(1, attempts.size(), attempts.stream().map(DeliveryAttempt::getStatus)
                .map(Enum::name).collect(Collectors.joining(",")));
        return attempts.getFirst();
    }

    private int attemptCount(UUID notificationId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from delivery_attempts where notification_id = ?", Integer.class, notificationId);
    }

    /** Runs {@code n} calls released together by one latch and returns their results. */
    private static <T> List<T> concurrently(int n, Callable<T> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.call();
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
