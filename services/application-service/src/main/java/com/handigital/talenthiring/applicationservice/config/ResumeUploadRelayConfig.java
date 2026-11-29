package com.handigital.talenthiring.applicationservice.config;

import com.handigital.talenthiring.applicationservice.service.ApplicationResumeUploadRelay;
import com.handigital.talenthiring.applicationservice.service.ResumeUploadRelayScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Duration;

/**
 * Resume upload relay (Phase B, F2): a dedicated RestClient with explicit
 * timeouts (no client-side retries — retrying is the relay's job; the read
 * timeout covers document-service's malware scan) and the relay's scheduler.
 * Separate from the staff-request RestClients, which are unchanged.
 *
 * F10: the relay is OFF unless application.resume-upload.relay.enabled=true
 * (RESUME_UPLOAD_RELAY_ENABLED). When on, startup fails — in every profile —
 * unless Application Service's own service-token signing key is explicitly
 * configured (the bundled DEV/TEST key is never good enough to talk to
 * another service's upload boundary) and document-service's URL is a valid
 * http(s) URL. An invalid key already fails startup in ServiceTokenKeyConfig.
 */
@Configuration
@EnableConfigurationProperties(ResumeUploadRelayProperties.class)
public class ResumeUploadRelayConfig {

    static final String ENABLED_PROPERTY = "application.resume-upload.relay.enabled";
    static final String SIGNING_KEY_PROPERTY = "application-service.service-token.private-key";
    static final String DOCUMENT_SERVICE_URL_PROPERTY = "document-service.base-url";

    @Bean
    public RestClient resumeUploadDocumentServiceRestClient(
            @Value("${document-service.base-url}") String baseUrl,
            @Value("${application.resume-upload.connect-timeout:2s}") Duration connectTimeout,
            @Value("${application.resume-upload.read-timeout:60s}") Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    @Bean
    @ConditionalOnProperty(name = ENABLED_PROPERTY, havingValue = "true")
    public ResumeUploadRelayStartupCheck resumeUploadRelayStartupCheck(Environment environment) {
        return new ResumeUploadRelayStartupCheck(environment);
    }

    @Bean
    @ConditionalOnProperty(name = ENABLED_PROPERTY, havingValue = "true")
    public ResumeUploadRelayScheduler resumeUploadRelayScheduler(ResumeUploadRelayStartupCheck startupCheck,
                                                                 ApplicationResumeUploadRelay relay,
                                                                 ResumeUploadRelayProperties properties) {
        return new ResumeUploadRelayScheduler(relay, properties);
    }

    /** Fails construction (so startup) when the enabled relay is not safely configured. Never echoes values. */
    public static final class ResumeUploadRelayStartupCheck {

        ResumeUploadRelayStartupCheck(Environment environment) {
            String key = environment.getProperty(SIGNING_KEY_PROPERTY);
            if (key == null || key.isBlank()) {
                throw new IllegalStateException(ENABLED_PROPERTY + "=true requires APPLICATION_SERVICE_TOKEN_PRIVATE_KEY ("
                        + SIGNING_KEY_PROPERTY + ") to be configured; the bundled development key is never used "
                        + "for resume uploads.");
            }
            String url = environment.getProperty(DOCUMENT_SERVICE_URL_PROPERTY);
            if (!isHttpUrl(url)) {
                throw new IllegalStateException(ENABLED_PROPERTY + "=true requires DOCUMENT_SERVICE_URL ("
                        + DOCUMENT_SERVICE_URL_PROPERTY + ") to be an http(s) URL.");
            }
        }

        private static boolean isHttpUrl(String value) {
            if (value == null || value.isBlank()) {
                return false;
            }
            try {
                URI uri = URI.create(value.trim());
                return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && uri.getHost() != null;
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }
    }
}
