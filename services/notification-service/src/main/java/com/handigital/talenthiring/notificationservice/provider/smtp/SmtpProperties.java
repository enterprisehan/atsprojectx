package com.handigital.talenthiring.notificationservice.provider.smtp;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * SMTP settings for SmtpEmailProvider ({@code notification.smtp.*}, every value
 * from a NOTIFICATION_SMTP_* environment variable). Only checked when
 * {@code notification.provider=smtp}; validate() then fails startup on any
 * problem rather than letting the service run unable to send.
 *
 * Defaults are safe, not convenient: no host, no from address, AUTH and
 * STARTTLS on, short timeouts. A local relay without AUTH or TLS must say so
 * explicitly. Credentials have no default, and neither they nor any other
 * value ever appear in toString() or a validation message.
 */
@ConfigurationProperties("notification.smtp")
public record SmtpProperties(
        String host,
        @DefaultValue("587") int port,
        String username,
        String password,
        @DefaultValue("true") boolean auth,
        @DefaultValue("true") boolean starttls,
        String from,
        @DefaultValue("5s") Duration connectionTimeout,
        @DefaultValue("10s") Duration timeout,
        @DefaultValue("10s") Duration writeTimeout
) {

    static final Duration MIN_TIMEOUT = Duration.ofSeconds(1);
    static final Duration MAX_CONNECTION_TIMEOUT = Duration.ofSeconds(60);
    static final Duration MAX_IO_TIMEOUT = Duration.ofSeconds(120);

    /** Every configuration problem at once; empty when the settings are usable. */
    public List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (isBlank(host)) {
            problems.add("notification.smtp.host is required");
        } else if (host.chars().anyMatch(Character::isWhitespace) || host.contains("/") || host.length() > 253) {
            problems.add("notification.smtp.host must be a plain host name or IP address");
        }
        if (port < 1 || port > 65535) {
            problems.add("notification.smtp.port must be between 1 and 65535");
        }
        if (isBlank(from)) {
            problems.add("notification.smtp.from is required");
        } else if (!isValidAddress(from)) {
            problems.add("notification.smtp.from must be a single valid email address");
        }
        if (auth && (isBlank(username) || isBlank(password))) {
            problems.add("notification.smtp.username and notification.smtp.password are required "
                    + "when notification.smtp.auth=true");
        }
        checkTimeout("connection-timeout", connectionTimeout, MAX_CONNECTION_TIMEOUT, problems);
        checkTimeout("timeout", timeout, MAX_IO_TIMEOUT, problems);
        checkTimeout("write-timeout", writeTimeout, MAX_IO_TIMEOUT, problems);
        return problems;
    }

    /** Throws one IllegalStateException naming every problem; never echoes a configured value. */
    public void validate() {
        List<String> problems = problems();
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Invalid SMTP configuration for notification.provider=smtp: "
                    + String.join("; ", problems));
        }
    }

    private static void checkTimeout(String name, Duration value, Duration max, List<String> problems) {
        if (value == null || value.compareTo(MIN_TIMEOUT) < 0 || value.compareTo(max) > 0) {
            problems.add("notification.smtp." + name + " must be between " + MIN_TIMEOUT.toSeconds()
                    + "s and " + max.toSeconds() + "s");
        }
    }

    private static boolean isValidAddress(String address) {
        if (address.indexOf('\r') >= 0 || address.indexOf('\n') >= 0 || address.contains(",")) {
            return false;
        }
        try {
            new InternetAddress(address, true).validate();
            return true;
        } catch (AddressException exception) {
            return false;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Override
    public String toString() {
        return "SmtpProperties[port=" + port + ", auth=" + auth + ", starttls=" + starttls
                + ", host, from, username, password redacted]";
    }
}
