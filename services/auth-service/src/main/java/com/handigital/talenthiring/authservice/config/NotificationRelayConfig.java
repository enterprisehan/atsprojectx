package com.handigital.talenthiring.authservice.config;

import com.handigital.talenthiring.authservice.service.CandidateActivationNotificationRelay;
import com.handigital.talenthiring.authservice.service.NotificationRelayScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Auth → Notification hand-off (Candidate Lifecycle Step 3): the dedicated
 * Notification Service RestClient (explicit timeouts, no retries — retrying is
 * the relay's job) and the relay's own scheduler. The base URL comes only from
 * configuration (NOTIFICATION_SERVICE_URL); there is no default host.
 */
@Configuration
@EnableConfigurationProperties(NotificationRelayProperties.class)
public class NotificationRelayConfig {

    @Bean
    public RestClient notificationServiceRestClient(
            @Value("${notification-service.base-url:}") String baseUrl,
            @Value("${notification-service.connect-timeout:2s}") Duration connectTimeout,
            @Value("${notification-service.read-timeout:5s}") Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = org.slf4j.MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        request.getHeaders().set("X-Correlation-Id", correlationId);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }

    @Bean
    @ConditionalOnProperty(name = "auth.notification-outbox.relay.enabled", havingValue = "true")
    public NotificationRelayScheduler candidateActivationRelayScheduler(
            CandidateActivationNotificationRelay relay, NotificationRelayProperties properties,
            @Value("${notification-service.base-url:}") String baseUrl) {
        return new NotificationRelayScheduler(relay, properties, baseUrl);
    }
}
