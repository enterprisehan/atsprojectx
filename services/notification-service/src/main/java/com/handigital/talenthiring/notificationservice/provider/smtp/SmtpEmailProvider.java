package com.handigital.talenthiring.notificationservice.provider.smtp;

import com.handigital.talenthiring.notificationservice.provider.ChannelProvider;
import com.handigital.talenthiring.notificationservice.provider.DeliveryRequest;
import com.handigital.talenthiring.notificationservice.provider.ProviderResult;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Sends one notification as one plain-text email over SMTP. One deliver() call
 * is one SMTP attempt — no retry here; retries belong to the delivery layer.
 *
 * Transport only: the subject and body arrive already rendered in
 * DeliveryRequest.content (no content → PERMANENT_FAILURE, never a made-up
 * message). From is the configured address, never caller-supplied. Only
 * From, To, Subject, a text/plain body and a Message-ID are set. The
 * Message-ID is derived from the notification ID, so every attempt for one
 * notification carries the same one (receivers can recognise a repeat), and
 * it is the providerMessageId of a SUCCESS.
 *
 * Every SMTP outcome becomes a ProviderResult whose error is a fixed code and
 * short text — at most an SMTP reply code, never the server's reply text, a
 * stack trace or a credential. Logs carry the notification ID and outcome
 * only: no address, subject, body or credential.
 */
public class SmtpEmailProvider implements ChannelProvider {

    public static final String NAME = "smtp";

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailProvider.class);

    private final JavaMailSender mailSender;
    private final InternetAddress from;

    public SmtpEmailProvider(JavaMailSender mailSender, InternetAddress from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    /** Validates the settings (failing on any problem) and builds the provider with bounded timeouts. */
    public static SmtpEmailProvider create(SmtpProperties properties) {
        properties.validate();

        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setProtocol("smtp");
        sender.setHost(properties.host().trim());
        sender.setPort(properties.port());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        if (properties.auth()) {
            sender.setUsername(properties.username());
            sender.setPassword(properties.password());
        }

        Properties mail = sender.getJavaMailProperties();
        mail.setProperty("mail.smtp.auth", String.valueOf(properties.auth()));
        // STARTTLS on means required: never silently fall back to plain text.
        mail.setProperty("mail.smtp.starttls.enable", String.valueOf(properties.starttls()));
        mail.setProperty("mail.smtp.starttls.required", String.valueOf(properties.starttls()));
        if (properties.starttls()) {
            mail.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        }
        mail.setProperty("mail.smtp.connectiontimeout", String.valueOf(properties.connectionTimeout().toMillis()));
        mail.setProperty("mail.smtp.timeout", String.valueOf(properties.timeout().toMillis()));
        mail.setProperty("mail.smtp.writetimeout", String.valueOf(properties.writeTimeout().toMillis()));

        try {
            return new SmtpEmailProvider(sender, new InternetAddress(properties.from().trim(), true));
        } catch (AddressException exception) {
            // Unreachable after validate(); the address itself is never echoed.
            throw new IllegalStateException("notification.smtp.from must be a single valid email address");
        }
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ProviderResult deliver(DeliveryRequest request) {
        ProviderResult result = send(request);
        if (result.isSuccess()) {
            log.info("Notification {} delivered by provider=smtp result=SUCCESS", request.notificationId());
        } else {
            log.warn("Notification {} not delivered by provider=smtp result={} ({})",
                    request.notificationId(), result.outcome(), code(result.error()));
        }
        return result;
    }

    private ProviderResult send(DeliveryRequest request) {
        if (request.content() == null) {
            return ProviderResult.permanentFailure(NAME, "CONTENT_MISSING: no rendered subject/body to send");
        }
        InternetAddress to = recipient(request.recipientEmail());
        if (to == null) {
            return ProviderResult.permanentFailure(NAME, "INVALID_RECIPIENT: recipient email address is not valid");
        }

        MimeMessage message = mailSender.createMimeMessage();
        String messageId = "<" + request.notificationId() + "@" + domainOf(from) + ">";
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(request.content().subject() == null ? "" : request.content().subject());
            helper.setText(request.content().textBody(), false);
            // JavaMailSenderImpl keeps a Message-ID that is set before sending.
            message.setHeader("Message-ID", messageId);
        } catch (MessagingException exception) {
            return ProviderResult.permanentFailure(NAME, "SMTP_MESSAGE_INVALID: message could not be built");
        }

        try {
            mailSender.send(message);
            return ProviderResult.success(NAME, messageId);
        } catch (MailException exception) {
            return classify(exception);
        }
    }

    /** Conservative classification: anything not clearly permanent is retryable. */
    static ProviderResult classify(MailException exception) {
        if (exception instanceof MailAuthenticationException) {
            return ProviderResult.permanentFailure(NAME, "SMTP_AUTH_FAILED: SMTP server rejected the configured credentials");
        }
        if (exception instanceof MailParseException || exception instanceof MailPreparationException) {
            return ProviderResult.permanentFailure(NAME, "SMTP_MESSAGE_INVALID: message could not be prepared");
        }

        List<Throwable> causes = causes(exception);
        for (Throwable cause : causes) {
            if (cause instanceof AuthenticationFailedException) {
                return ProviderResult.permanentFailure(NAME, "SMTP_AUTH_FAILED: SMTP server rejected the configured credentials");
            }
        }
        for (Throwable cause : causes) {
            if (cause instanceof SMTPAddressFailedException rejected) {
                return byReplyCode(rejected.getReturnCode(), "SMTP_RECIPIENT_REJECTED", "SMTP server rejected the recipient");
            }
            if (cause instanceof SMTPSenderFailedException rejected) {
                return byReplyCode(rejected.getReturnCode(), "SMTP_SENDER_REJECTED", "SMTP server rejected the sender");
            }
            if (cause instanceof SMTPSendFailedException rejected) {
                return byReplyCode(rejected.getReturnCode(), "SMTP_SEND_REJECTED", "SMTP server rejected the message");
            }
        }
        for (Throwable cause : causes) {
            if (cause instanceof SSLException
                    || (cause instanceof MessagingException && String.valueOf(cause.getMessage()).contains("STARTTLS"))) {
                return ProviderResult.permanentFailure(NAME, "SMTP_TLS_FAILED: TLS could not be established with the SMTP server");
            }
        }
        for (Throwable cause : causes) {
            if (cause instanceof SocketTimeoutException) {
                return ProviderResult.retryableFailure(NAME, "SMTP_TIMEOUT: SMTP server did not respond in time");
            }
        }
        for (Throwable cause : causes) {
            if (cause instanceof IOException) {
                return ProviderResult.retryableFailure(NAME, "SMTP_UNAVAILABLE: SMTP server could not be reached");
            }
        }
        return ProviderResult.retryableFailure(NAME, "SMTP_FAILURE: SMTP delivery failed");
    }

    /** 4xx is a temporary refusal, 5xx a permanent one; anything else is treated as temporary. */
    private static ProviderResult byReplyCode(int replyCode, String code, String text) {
        if (replyCode >= 500 && replyCode < 600) {
            return ProviderResult.permanentFailure(NAME, code + ": " + text + " (" + replyCode + ")");
        }
        String reply = replyCode >= 400 && replyCode < 500 ? " (" + replyCode + ")" : "";
        return ProviderResult.retryableFailure(NAME, "SMTP_TEMPORARY_FAILURE: " + text + " temporarily" + reply);
    }

    /** Every exception reachable through causes, chained MessagingExceptions and per-message failures. */
    private static List<Throwable> causes(Throwable root) {
        List<Throwable> found = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Throwable> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            Throwable next = pending.poll();
            if (next == null || !seen.add(next)) {
                continue;
            }
            found.add(next);
            if (next.getCause() != null) {
                pending.add(next.getCause());
            }
            if (next instanceof MessagingException messaging && messaging.getNextException() != null) {
                pending.add(messaging.getNextException());
            }
            if (next instanceof MailSendException send) {
                pending.addAll(List.of(send.getMessageExceptions()));
            }
        }
        return found;
    }

    /** The recipient as one strictly valid address, or null; never a list and never a header break. */
    private static InternetAddress recipient(String email) {
        if (email == null || email.isBlank() || email.indexOf('\r') >= 0 || email.indexOf('\n') >= 0
                || email.contains(",") || email.contains(";")) {
            return null;
        }
        try {
            InternetAddress address = new InternetAddress(email.trim(), true);
            address.validate();
            return address.getPersonal() == null ? address : null;
        } catch (AddressException exception) {
            return null;
        }
    }

    private static String domainOf(InternetAddress address) {
        String value = address.getAddress();
        return value.substring(value.lastIndexOf('@') + 1);
    }

    private static String code(String error) {
        if (error == null) {
            return "";
        }
        int colon = error.indexOf(':');
        return colon < 0 ? error : error.substring(0, colon);
    }
}
