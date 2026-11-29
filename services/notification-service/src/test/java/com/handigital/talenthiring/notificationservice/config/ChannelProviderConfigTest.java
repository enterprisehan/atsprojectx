package com.handigital.talenthiring.notificationservice.config;

import com.handigital.talenthiring.notificationservice.provider.ChannelProvider;
import com.handigital.talenthiring.notificationservice.provider.LoggingProvider;
import com.handigital.talenthiring.notificationservice.provider.smtp.SmtpEmailProvider;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSender;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Provider selection alone, in a minimal context — no database, no web layer, no SMTP connection. */
class ChannelProviderConfigTest {

    private static final String[] VALID_SMTP = {
            "notification.smtp.host=127.0.0.1",
            "notification.smtp.port=2525",
            "notification.smtp.auth=false",
            "notification.smtp.starttls=false",
            "notification.smtp.from=notifications@example.com"
    };

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(ChannelProviderConfig.class);

    @Test
    void noConfiguration_selectsTheLoggingProvider() {
        runner.run(context -> assertInstanceOf(LoggingProvider.class, context.getBean(ChannelProvider.class)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"logging", "LOGGING", " logging "})
    void explicitLogging_selectsTheLoggingProvider(String value) {
        runner.withPropertyValues("notification.provider=" + value)
                .run(context -> assertInstanceOf(LoggingProvider.class, context.getBean(ChannelProvider.class)));
    }

    @Test
    void logging_ignoresIncompleteSmtpSettings() {
        runner.withPropertyValues("notification.provider=logging", "notification.smtp.host=")
                .run(context -> assertInstanceOf(LoggingProvider.class, context.getBean(ChannelProvider.class)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"smtp", "SMTP", " smtp "})
    void smtpWithValidSettings_selectsTheSmtpProvider(String value) {
        runner.withPropertyValues(VALID_SMTP).withPropertyValues("notification.provider=" + value).run(context -> {
            assertInstanceOf(SmtpEmailProvider.class, context.getBean(ChannelProvider.class));
            assertEquals("smtp", context.getBean(ChannelProvider.class).name());
            // The mail sender lives inside the provider: no bean a health check could pick up.
            assertTrue(context.getBeansOfType(JavaMailSender.class).isEmpty());
        });
    }

    @Test
    void smtpWithAuthAndCredentials_isAccepted() {
        runner.withPropertyValues(VALID_SMTP)
                .withPropertyValues("notification.provider=smtp", "notification.smtp.auth=true",
                        "notification.smtp.username=user", "notification.smtp.password=pw")
                .run(context -> assertInstanceOf(SmtpEmailProvider.class, context.getBean(ChannelProvider.class)));
    }

    @Test
    void smtpWithDefaultSettings_failsStartup_insteadOfFallingBackToLogging() {
        runner.withPropertyValues("notification.provider=smtp").run(context -> {
            String message = rootMessage(context.getStartupFailure());
            assertTrue(message.contains("Invalid SMTP configuration for notification.provider=smtp"), message);
            assertTrue(message.contains("notification.smtp.host is required"), message);
            assertTrue(message.contains("notification.smtp.from is required"), message);
            assertTrue(message.contains("required when notification.smtp.auth=true"), message);
        });
    }

    @Test
    void smtpWithAuthButNoPassword_failsStartup_withoutEchoingTheUsername() {
        runner.withPropertyValues(VALID_SMTP)
                .withPropertyValues("notification.provider=smtp", "notification.smtp.auth=true",
                        "notification.smtp.username=secret-user-name")
                .run(context -> {
                    String message = rootMessage(context.getStartupFailure());
                    assertTrue(message.contains("notification.smtp.password are required"), message);
                    assertFalse(message.contains("secret-user-name"), message);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"sms", "kafka", "logging2", "smtps", ""})
    void unsupportedProvider_failsStartupClearly(String value) {
        runner.withPropertyValues("notification.provider=" + value).run(context -> {
            String message = rootMessage(context.getStartupFailure());
            assertTrue(message.contains("Unsupported notification.provider"), message);
            assertTrue(message.contains("supported providers: logging, smtp"), message);
        });
    }

    private static String rootMessage(Throwable failure) {
        assertNotNull(failure, "startup should fail");
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertInstanceOf(IllegalStateException.class, root);
        return root.getMessage();
    }
}
