package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.entity.DeliveryAttempt;
import com.handigital.talenthiring.notificationservice.entity.DeliveryAttemptStatus;
import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import com.handigital.talenthiring.notificationservice.mapper.DeliveryRequestMapper;
import com.handigital.talenthiring.notificationservice.provider.ChannelProvider;
import com.handigital.talenthiring.notificationservice.provider.DeliveryRequest;
import com.handigital.talenthiring.notificationservice.provider.smtp.SmtpEmailProvider;
import com.handigital.talenthiring.notificationservice.repository.DeliveryAttemptRepository;
import com.handigital.talenthiring.notificationservice.repository.NotificationRepository;
import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher.Outcome;
import com.handigital.talenthiring.notificationservice.testsupport.FakeSmtpServer;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * The unchanged Step 7 dispatcher with notification.provider=smtp, delivering
 * to the local FakeSmtpServer through the real application context.
 *
 * There is no template engine yet (Step 9), so production requests carry no
 * content. Here the mapper is spied to attach a fixed test subject/body — a
 * stand-in for rendering that exists only in this test.
 */
@SpringBootTest(properties = {
        "notification.provider=smtp",
        "notification.smtp.host=127.0.0.1",
        "notification.smtp.auth=false",
        "notification.smtp.starttls=false",
        "notification.smtp.from=notifications@talent-hiring.test",
        "notification.smtp.connection-timeout=2s",
        "notification.smtp.timeout=2s",
        "notification.smtp.write-timeout=2s"
})
class SmtpDispatchIntegrationTest {

    private static final FakeSmtpServer SERVER = startServer();
    private static final String TENANT = "tenant-a";
    private static final String EMAIL = "asha.candidate@example.com";

    @DynamicPropertySource
    static void smtpPort(DynamicPropertyRegistry registry) {
        registry.add("notification.smtp.port", SERVER::port);
    }

    @AfterAll
    static void stopServer() throws IOException {
        SERVER.close();
    }

    @MockitoSpyBean
    private DeliveryRequestMapper mapper;

    @Autowired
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
    private ApplicationContext context;

    @BeforeEach
    void reset() {
        SERVER.reset();
        jdbcTemplate.update("delete from delivery_attempts");
        jdbcTemplate.update("delete from notifications");
    }

    @Test
    void configuredProvider_isSmtp_andNoMailSenderBeanExists() {
        assertInstanceOf(SmtpEmailProvider.class, provider);
        assertTrue(context.getBeansOfType(JavaMailSender.class).isEmpty(),
                "no JavaMailSender bean, so no mail health check can open SMTP connections");
    }

    @Test
    void dispatch_sendsTheEmail_attemptSucceeded_notificationSent() throws Exception {
        withRenderedContent();
        Notification notification = queued();

        NotificationDispatcher.DispatchResult result = dispatcher.dispatch(TENANT, notification.getId());

        assertEquals(Outcome.SENT, result.outcome());
        assertEquals("SENT", status(notification.getId()));
        DeliveryAttempt attempt = onlyAttempt(notification.getId());
        assertEquals(DeliveryAttemptStatus.SUCCEEDED, attempt.getStatus());
        assertEquals("smtp", attempt.getProvider());
        assertEquals("<" + notification.getId() + "@talent-hiring.test>", attempt.getProviderMessageId());

        assertEquals(1, SERVER.received().size());
        MimeMessage message = SERVER.received().getFirst().parse();
        assertEquals(EMAIL, message.getAllRecipients()[0].toString());
        assertEquals("Test subject", message.getSubject());
        assertEquals(attempt.getProviderMessageId(), message.getMessageID());
    }

    @Test
    void withoutRenderedContent_theAttemptFailsPermanently_andNothingIsSent() {
        Notification notification = queued();

        assertEquals(Outcome.FAILED, dispatcher.dispatch(TENANT, notification.getId()).outcome());

        DeliveryAttempt attempt = onlyAttempt(notification.getId());
        assertEquals(DeliveryAttemptStatus.PERMANENT_FAILURE, attempt.getStatus());
        assertEquals("PROVIDER_PERMANENT", attempt.getErrorCode());
        assertTrue(attempt.getErrorMessage().startsWith("CONTENT_MISSING"), attempt.getErrorMessage());
        assertEquals(0, SERVER.connections());
        assertEquals("FAILED", status(notification.getId()));
    }

    @Test
    void temporarySmtpRefusal_isARetryableAttempt_andTheNotificationIsRequeuedForLater() {
        withRenderedContent();
        SERVER.dataReply("451 4.3.0 Try again later");
        Notification notification = queued();

        assertEquals(Outcome.RETRY_SCHEDULED, dispatcher.dispatch(TENANT, notification.getId()).outcome());
        DeliveryAttempt attempt = onlyAttempt(notification.getId());
        assertEquals(DeliveryAttemptStatus.RETRYABLE_FAILURE, attempt.getStatus());
        assertEquals("PROVIDER_RETRYABLE", attempt.getErrorCode());
        assertTrue(attempt.getErrorMessage().startsWith("SMTP_TEMPORARY_FAILURE"), attempt.getErrorMessage());
        assertFalse(attempt.getErrorMessage().contains("Try again later"));
        assertEquals("QUEUED", status(notification.getId()));

        // Not due yet: nothing is sent again before the backoff passes.
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT, notification.getId()).outcome());
        assertEquals(1, SERVER.connections());
    }

    @Test
    void temporarySmtpRefusal_thenTheRetrySucceeds_exactlyOneEmailIsDelivered() throws Exception {
        withRenderedContent();
        SERVER.dataReply("451 4.3.0 Try again later");
        Notification notification = queued();
        assertEquals(Outcome.RETRY_SCHEDULED, dispatcher.dispatch(TENANT, notification.getId()).outcome());
        assertTrue(SERVER.received().isEmpty(), "the refused message was not accepted");

        SERVER.dataReply("250 OK queued");
        jdbcTemplate.update("update notifications set next_attempt_at = now() - interval '1 second' where id = ?",
                notification.getId());
        NotificationDispatcher.DispatchResult retry = dispatcher.dispatchNext();

        assertEquals(Outcome.SENT, retry.outcome());
        assertEquals(2, retry.attemptNumber());
        assertEquals("SENT", status(notification.getId()));
        assertEquals(1, SERVER.received().size(), "exactly one email delivered");
        assertEquals(EMAIL, SERVER.received().getFirst().parse().getAllRecipients()[0].toString());
        assertEquals(List.of(DeliveryAttemptStatus.RETRYABLE_FAILURE, DeliveryAttemptStatus.SUCCEEDED),
                attemptRepository.findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(TENANT, notification.getId())
                        .stream().map(DeliveryAttempt::getStatus).toList());

        // And never again.
        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatchNext().outcome());
        assertEquals(1, SERVER.received().size());
    }

    @Test
    void rejectedRecipient_isAPermanentAttempt() {
        withRenderedContent();
        SERVER.rcptReply("550 5.1.1 User unknown");
        Notification notification = queued();

        assertEquals(Outcome.FAILED, dispatcher.dispatch(TENANT, notification.getId()).outcome());
        DeliveryAttempt attempt = onlyAttempt(notification.getId());
        assertEquals(DeliveryAttemptStatus.PERMANENT_FAILURE, attempt.getStatus());
        assertTrue(attempt.getErrorMessage().startsWith("SMTP_RECIPIENT_REJECTED"), attempt.getErrorMessage());
        assertEquals("FAILED", status(notification.getId()));
    }

    @Test
    void alreadySentNotification_isNotEmailedTwice() {
        withRenderedContent();
        Notification notification = queued();
        dispatcher.dispatch(TENANT, notification.getId());

        assertEquals(Outcome.NOT_CLAIMED, dispatcher.dispatch(TENANT, notification.getId()).outcome());
        assertEquals(1, SERVER.received().size());
    }

    // ================================================================ helpers

    /** Test-only stand-in for Step 9 rendering: attach a fixed subject/body to the real request. */
    private void withRenderedContent() {
        doAnswer(invocation -> {
            DeliveryRequest real = (DeliveryRequest) invocation.callRealMethod();
            return new DeliveryRequest(real.notificationId(), real.notificationType(), real.recipientType(),
                    real.recipientId(), real.recipientEmail(), real.recipientName(), real.templateVersion(),
                    real.variables(), new DeliveryRequest.Content("Test subject", "Test body"));
        }).when(mapper).toDeliveryRequest(any());
    }

    private Notification queued() {
        return notificationRepository.saveAndFlush(new Notification(
                TENANT, "offer-service", UUID.randomUUID(), "INTAKE_TEST", 1,
                RecipientType.CANDIDATE, "501", EMAIL, "Asha Candidate",
                "{\"candidateName\":\"Asha\"}", null, null, OffsetDateTime.now(), "a".repeat(64)));
    }

    private String status(UUID id) {
        return jdbcTemplate.queryForObject("select status from notifications where id = ?", String.class, id);
    }

    private DeliveryAttempt onlyAttempt(UUID notificationId) {
        List<DeliveryAttempt> attempts =
                attemptRepository.findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(TENANT, notificationId);
        assertEquals(1, attempts.size());
        return attempts.getFirst();
    }

    private static FakeSmtpServer startServer() {
        try {
            return new FakeSmtpServer();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
