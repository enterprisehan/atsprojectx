package com.handigital.talenthiring.offerservice.config;

import com.handigital.talenthiring.offerservice.service.NotificationRelayScheduler;
import com.handigital.talenthiring.offerservice.service.OfferNotificationRelay;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Offer → Notification delivery (Step 10C): the dedicated Notification
 * Service RestClient (explicit connect/read timeouts, no retries — retrying is
 * the relay's job) and the relay's own scheduler. The base URL comes only from
 * configuration (NOTIFICATION_SERVICE_URL); there is no default host.
 */
@Configuration
@EnableConfigurationProperties(NotificationRelayProperties.class)
public class NotificationRelayConfig {

    @Bean
    public RestClient notificationServiceRestClient(
            @Value("${notification-service.base-url:}") String baseUrl,
            @Value("${notification-service.connect-timeout}") Duration connectTimeout,
            @Value("${notification-service.read-timeout}") Duration readTimeout) {
        return ExternalServiceClientConfig.restClient(baseUrl, connectTimeout, readTimeout);
    }

    @Bean
    @ConditionalOnProperty(name = "offer.notification-outbox.relay.enabled", havingValue = "true")
    public NotificationRelayScheduler notificationRelayScheduler(
            OfferNotificationRelay relay, NotificationRelayProperties properties,
            @Value("${notification-service.base-url:}") String baseUrl) {
        return new NotificationRelayScheduler(relay, properties, baseUrl);
    }
}
