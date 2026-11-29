package com.handigital.talenthiring.notificationservice.provider.smtp;

import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import com.handigital.talenthiring.notificationservice.provider.ChannelProvider;
import com.handigital.talenthiring.notificationservice.provider.DeliveryRequest;
import com.handigital.talenthiring.notificationservice.provider.ProviderResult;
import com.handigital.talenthiring.notificationservice.provider.ProviderResult.Outcome;
import com.handigital.talenthiring.notificationservice.testsupport.FakeSmtpServer;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SmtpEmailProvider against the local FakeSmtpServer: a real SMTP conversation
 * over a loopback socket, never an external server.
 */
@ExtendWith(OutputCaptureExtension.class)
class SmtpEmailProviderTest {

    private static final String FROM = "notifications@talent-hiring.test";
    private static final String TO = "asha.candidate@example.com";
    private static final String SUBJECT = "Subject line that must not be logged";
    private static final String BODY = "Body text that must not be logged.\nSecond line.";
    private static final String USERNAME = "smtp-user-must-not-leak";
    private static final String PASSWORD = "smtp-password-must-not-leak";

    private static FakeSmtpServer server;

    private final UUID notificationId = UUID.randomUUID();

    @BeforeAll
    static void startServer() throws Exception {
        server = new FakeSmtpServer();
    }

    @AfterAll
    static void stopServer() throws Exception {
        server.close();
    }

    @BeforeEach
    void resetServer() {
        server.reset();
    }

    // ================================================================ BASICS

    @Test
    void isAChannelProvider_namedSmtp() {
        ChannelProvider provider = provider(false);
        assertEquals("smtp", provider.name());
        assertInstanceOf(SmtpEmailProvider.class, provider);
    }

    // =============================================================== SUCCESS

    @Test
    void validRequest_sendsExactlyOnePlainTextMessage_withExpectedHeaders() throws Exception {
        ProviderResult result = provider(false).deliver(request(TO));

        assertEquals(Outcome.SUCCESS, result.outcome());
        assertEquals("smtp", result.providerName());
        assertNull(result.error());
        assertEquals(1, server.received().size());
        assertEquals(1, server.connections());

        FakeSmtpServer.Received received = server.received().getFirst();
        assertEquals(FROM, received.mailFrom());
        assertEquals(List.of(TO), received.rcptTo());

        MimeMessage message = received.parse();
        assertEquals(List.of(new InternetAddress(FROM)), List.of(message.getFrom()));
        assertEquals(List.of(new InternetAddress(TO)), List.of(message.getAllRecipients()));
        assertEquals(SUBJECT, message.getSubject());
        assertTrue(message.isMimeType("text/plain"), message.getContentType());
        assertEquals(BODY.replace("\n", "\r\n"), ((String) message.getContent()).stripTrailing());
    }

    @Test
    void providerMessageId_isDerivedFromTheNotification_andIsTheSentMessageId() throws Exception {
        ProviderResult first = provider(false).deliver(request(TO));
        ProviderResult again = provider(false).deliver(request(TO));

        String expected = "<" + notificationId + "@talent-hiring.test>";
        assertEquals(expected, first.providerMessageId());
        assertEquals(expected, again.providerMessageId(), "every attempt for one notification has the same id");
        assertEquals(expected, server.received().getFirst().parse().getMessageID());
    }

    @Test
    void onlyTheMinimalHeadersAreSent() {
        provider(false).deliver(request(TO));

        String raw = server.received().getFirst().rawText().toLowerCase();
        String headers = raw.substring(0, raw.indexOf("\r\n\r\n"));
        for (String forbidden : List.of("x-", "authorization", "tenant", "bcc:", "cc:", "reply-to:")) {
            assertFalse(headers.contains("\r\n" + forbidden) || headers.startsWith(forbidden), forbidden + " in " + headers);
        }
    }

    @Test
    void nonAsciiSubjectAndBody_roundTripAsUtf8() throws Exception {
        DeliveryRequest request = request(TO, new DeliveryRequest.Content("Offre reçue — ✓", "Héllo Asha, ñ ✓"));

        assertTrue(provider(false).deliver(request).isSuccess());
        MimeMessage message = server.received().getFirst().parse();
        assertEquals("Offre reçue — ✓", message.getSubject());
        assertEquals("Héllo Asha, ñ ✓", ((String) message.getContent()).stripTrailing());
    }

    @Test
    void smtpAuth_withCorrectCredentials_succeeds() {
        server.requireAuth(USERNAME, PASSWORD);

        assertTrue(provider(true).deliver(request(TO)).isSuccess());
        assertEquals(1, server.received().size());
    }

    // ========================================================== REFUSED EARLY

    @Test
    void missingContent_isPermanent_andNothingIsSent() {
        ProviderResult result = provider(false).deliver(request(TO, null));

        assertFailure(result, Outcome.PERMANENT_FAILURE, "CONTENT_MISSING");
        assertEquals(0, server.connections());
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-an-email", "a@b@c", "Asha <asha@example.com>", "a@example.com, b@example.com",
            "a@example.com\r\nBcc: victim@example.com", "   "})
    void invalidRecipient_isPermanent_andNothingIsSent(String email) {
        ProviderResult result = provider(false).deliver(request(email));

        assertFailure(result, Outcome.PERMANENT_FAILURE, "INVALID_RECIPIENT");
        assertEquals(0, server.connections());
    }

    // ======================================================= SMTP REFUSALS

    @Test
    void recipientRejectedPermanently_isPermanent() {
        server.rcptReply("550 5.1.1 User unknown");

        assertFailure(provider(false).deliver(request(TO)), Outcome.PERMANENT_FAILURE, "SMTP_RECIPIENT_REJECTED");
    }

    @Test
    void recipientRefusedTemporarily_isRetryable() {
        server.rcptReply("450 4.2.1 Mailbox busy");

        assertFailure(provider(false).deliver(request(TO)), Outcome.RETRYABLE_FAILURE, "SMTP_TEMPORARY_FAILURE");
    }

    @Test
    void messageRefusedTemporarily_isRetryable() {
        server.dataReply("451 4.3.0 Try again later");

        assertFailure(provider(false).deliver(request(TO)), Outcome.RETRYABLE_FAILURE, "SMTP_TEMPORARY_FAILURE");
    }

    @Test
    void messageRejectedPermanently_isPermanent() {
        server.dataReply("554 5.6.0 Message rejected");

        assertFailure(provider(false).deliver(request(TO)), Outcome.PERMANENT_FAILURE, "SMTP_SEND_REJECTED");
    }

    @Test
    void senderRejected_isPermanent() {
        server.mailFromReply("553 5.7.1 Sender not allowed");

        ProviderResult result = provider(false).deliver(request(TO));

        assertEquals(Outcome.PERMANENT_FAILURE, result.outcome(), result.error());
    }

    @Test
    void wrongCredentials_arePermanent_notRetriedForever(CapturedOutput output) {
        server.requireAuth(USERNAME, "the-real-password");

        ProviderResult result = provider(true).deliver(request(TO));

        assertFailure(result, Outcome.PERMANENT_FAILURE, "SMTP_AUTH_FAILED");
        assertNoSecrets(result.error(), output.getAll());
    }

    @Test
    void starttlsRequiredButNotOffered_isAPermanentConfigurationFailure() {
        SmtpEmailProvider provider = SmtpEmailProvider.create(properties(false, true, Duration.ofSeconds(5)));

        assertFailure(provider.deliver(request(TO)), Outcome.PERMANENT_FAILURE, "SMTP_TLS_FAILED");
        assertEquals(0, server.received().size());
    }

    // =========================================================== CONNECTIVITY

    @Test
    void connectionRefused_isRetryable() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        SmtpEmailProvider provider = SmtpEmailProvider.create(new SmtpProperties("127.0.0.1", closedPort, null, null,
                false, false, FROM, Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(2)));

        assertFailure(provider.deliver(request(TO)), Outcome.RETRYABLE_FAILURE, "SMTP_UNAVAILABLE");
    }

    @Test
    void serverThatNeverAnswers_timesOut_andIsRetryable() {
        server.silent();
        SmtpEmailProvider provider = SmtpEmailProvider.create(properties(false, false, Duration.ofSeconds(1)));

        long started = System.nanoTime();
        ProviderResult result = provider.deliver(request(TO));
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;

        assertFailure(result, Outcome.RETRYABLE_FAILURE, "SMTP_TIMEOUT");
        assertTrue(elapsedMillis < 10_000, "bounded by the configured timeout, took " + elapsedMillis + "ms");
    }

    @Test
    void oneDeliverCall_isOneSmtpAttempt_evenOnFailure() {
        server.dataReply("451 4.3.0 Try again later");

        provider(false).deliver(request(TO));

        assertEquals(1, server.connections(), "no internal retry");
    }

    // ================================================================ LOGGING

    @Test
    void logsCarryTheNotificationIdAndOutcomeOnly(CapturedOutput output) {
        server.requireAuth(USERNAME, PASSWORD);
        provider(true).deliver(request(TO));
        server.reset();
        server.rcptReply("550 5.1.1 User unknown");
        provider(false).deliver(request(TO));

        String logged = output.getAll();
        assertTrue(logged.contains("Notification " + notificationId + " delivered by provider=smtp result=SUCCESS"), logged);
        assertTrue(logged.contains("result=PERMANENT_FAILURE (SMTP_RECIPIENT_REJECTED)"), logged);
        assertNoSecrets(logged);
        for (String sensitive : List.of(TO, SUBJECT, BODY, "Body text", "User unknown", "variable-value")) {
            assertFalse(logged.contains(sensitive), "log contains '" + sensitive + "'");
        }
    }

    @Test
    void resultsNeverCarryServerReplyText() {
        server.rcptReply("550 5.1.1 secret-internal-detail");

        ProviderResult result = provider(false).deliver(request(TO));

        assertFalse(result.error().contains("secret-internal-detail"), result.error());
        assertTrue(result.error().contains("(550)"), result.error());
    }

    // ================================================================ helpers

    private SmtpEmailProvider provider(boolean auth) {
        return SmtpEmailProvider.create(properties(auth, false, Duration.ofSeconds(5)));
    }

    private static SmtpProperties properties(boolean auth, boolean starttls, Duration timeout) {
        return new SmtpProperties("127.0.0.1", server.port(), auth ? USERNAME : null, auth ? PASSWORD : null,
                auth, starttls, FROM, timeout, timeout, timeout);
    }

    private DeliveryRequest request(String email) {
        return request(email, new DeliveryRequest.Content(SUBJECT, BODY));
    }

    private DeliveryRequest request(String email, DeliveryRequest.Content content) {
        return new DeliveryRequest(notificationId, "INTAKE_TEST", RecipientType.CANDIDATE, "501", email, "Asha",
                1, Map.of("candidateName", "variable-value"), content);
    }

    private static void assertFailure(ProviderResult result, Outcome outcome, String code) {
        assertEquals(outcome, result.outcome(), result.error());
        assertEquals("smtp", result.providerName());
        assertNull(result.providerMessageId());
        assertNotNull(result.error());
        assertTrue(result.error().startsWith(code + ":"), result.error());
        assertTrue(result.error().length() <= 200, result.error());
        assertNoSecrets(result.error());
    }

    private static void assertNoSecrets(String... texts) {
        for (String text : texts) {
            assertFalse(text.contains(PASSWORD), "password leaked");
            assertFalse(text.contains(USERNAME), "username leaked");
            assertFalse(text.contains("the-real-password"), "password leaked");
        }
    }
}
