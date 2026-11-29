package com.handigital.talenthiring.notificationservice.config;

import com.handigital.talenthiring.notificationservice.provider.ChannelProvider;
import com.handigital.talenthiring.notificationservice.provider.LoggingProvider;
import com.handigital.talenthiring.notificationservice.provider.smtp.SmtpEmailProvider;
import com.handigital.talenthiring.notificationservice.provider.smtp.SmtpProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;

/**
 * Selects the one ChannelProvider the service uses, by
 * {@code notification.provider}: {@code logging} (the default) or
 * {@code smtp}. Callers depend on the ChannelProvider interface only.
 *
 * An unknown name fails startup, and so does {@code smtp} with invalid SMTP
 * settings — another provider is never chosen silently. The mail sender is
 * built inside the provider, not exposed as a bean, so nothing else (such as
 * a health check) ever opens an SMTP connection.
 */
@Configuration
@EnableConfigurationProperties(SmtpProperties.class)
public class ChannelProviderConfig {

    @Bean
    public ChannelProvider channelProvider(@Value("${notification.provider:logging}") String configured,
                                           SmtpProperties smtpProperties) {
        String name = configured == null ? "" : configured.trim().toLowerCase(Locale.ROOT);
        return switch (name) {
            case LoggingProvider.NAME -> new LoggingProvider();
            case SmtpEmailProvider.NAME -> SmtpEmailProvider.create(smtpProperties);
            default -> throw new IllegalStateException(
                    "Unsupported notification.provider '" + configured + "'; supported providers: logging, smtp");
        };
    }
}
