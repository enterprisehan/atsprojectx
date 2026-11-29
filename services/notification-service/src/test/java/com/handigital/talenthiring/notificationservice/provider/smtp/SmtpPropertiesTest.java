package com.handigital.talenthiring.notificationservice.provider.smtp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class SmtpPropertiesTest {

    private static final String PASSWORD = "p4ss-must-not-appear";
    private static final Duration FIVE = Duration.ofSeconds(5);

    @Test
    void validWithoutAuth_needsNoCredentials() {
        SmtpProperties properties = new SmtpProperties("smtp.local", 25, null, null, false, false,
                "notifications@example.com", FIVE, FIVE, FIVE);

        assertTrue(properties.problems().isEmpty(), properties.problems().toString());
        assertDoesNotThrow(properties::validate);
        assertDoesNotThrow(() -> SmtpEmailProvider.create(properties));
    }

    @Test
    void validWithAuthAndStarttls() {
        SmtpProperties properties = new SmtpProperties("smtp.local", 587, "user", PASSWORD, true, true,
                "Talent Hiring <notifications@example.com>", FIVE, FIVE, FIVE);

        assertTrue(properties.problems().isEmpty(), properties.problems().toString());
    }

    @Test
    void authEnabled_requiresUsernameAndPassword() {
        assertProblem(new SmtpProperties("smtp.local", 587, "user", null, true, true,
                "n@example.com", FIVE, FIVE, FIVE), "username and notification.smtp.password are required");
        assertProblem(new SmtpProperties("smtp.local", 587, " ", PASSWORD, true, true,
                "n@example.com", FIVE, FIVE, FIVE), "username and notification.smtp.password are required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "smtp.example.com/path", "smtp example.com"})
    void hostIsRequiredAndPlain(String host) {
        assertEquals(1, new SmtpProperties(host, 25, null, null, false, false, "n@example.com",
                FIVE, FIVE, FIVE).problems().size());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 65536})
    void portMustBeValid(int port) {
        assertProblem(new SmtpProperties("smtp.local", port, null, null, false, false, "n@example.com",
                FIVE, FIVE, FIVE), "port must be between 1 and 65535");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not-an-address", "a@example.com, b@example.com", "a@example.com\r\nBcc: x@y.z"})
    void fromMustBeOneValidAddress(String from) {
        assertEquals(1, new SmtpProperties("smtp.local", 25, null, null, false, false, from,
                FIVE, FIVE, FIVE).problems().size());
    }

    @Test
    void timeoutsAreBounded() {
        assertProblem(new SmtpProperties("smtp.local", 25, null, null, false, false, "n@example.com",
                Duration.ZERO, FIVE, FIVE), "connection-timeout must be between 1s and 60s");
        assertProblem(new SmtpProperties("smtp.local", 25, null, null, false, false, "n@example.com",
                FIVE, Duration.ofMinutes(5), FIVE), "timeout must be between 1s and 120s");
        assertProblem(new SmtpProperties("smtp.local", 25, null, null, false, false, "n@example.com",
                FIVE, FIVE, null), "write-timeout must be between 1s and 120s");
    }

    @Test
    void validationFailure_listsEveryProblem_andNeverEchoesValues() {
        SmtpProperties invalid = new SmtpProperties("", 0, "secret-user", PASSWORD, true, true, "",
                Duration.ZERO, FIVE, FIVE);
        IllegalStateException failure = assertThrows(IllegalStateException.class, invalid::validate);

        assertTrue(failure.getMessage().contains("host is required"));
        assertTrue(failure.getMessage().contains("port must be"));
        assertTrue(failure.getMessage().contains("from is required"));
        assertTrue(failure.getMessage().contains("connection-timeout"));
        assertFalse(failure.getMessage().contains(PASSWORD));
        assertFalse(failure.getMessage().contains("secret-user"));
        assertThrows(IllegalStateException.class, () -> SmtpEmailProvider.create(invalid));
    }

    @Test
    void toString_redactsCredentialsAndAddresses() {
        String text = new SmtpProperties("smtp.secret-host.example", 587, "secret-user", PASSWORD, true, true,
                "from@example.com", FIVE, FIVE, FIVE).toString();

        assertFalse(text.contains(PASSWORD));
        assertFalse(text.contains("secret-user"));
        assertFalse(text.contains("smtp.secret-host.example"));
        assertFalse(text.contains("from@example.com"));
        assertTrue(text.contains("redacted"));
    }

    private static void assertProblem(SmtpProperties properties, String expected) {
        assertTrue(properties.problems().stream().anyMatch(problem -> problem.contains(expected)),
                properties.problems().toString());
    }
}
