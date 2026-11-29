package com.handigital.talenthiring.applicationservice.config;

import com.handigital.talenthiring.applicationservice.service.CandidateAccountProvisioningRelay;
import com.handigital.talenthiring.applicationservice.service.ProvisioningRelayScheduler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Candidate account provisioning relay (Candidate Lifecycle Step 4): dedicated
 * RestClients with explicit connect/read timeouts (no client-side retries —
 * retrying is the relay's job) and the relay's scheduler. Separate from the
 * staff-request RestClients in ExternalServiceClientConfig, which are unchanged.
 */
@Configuration
@EnableConfigurationProperties(ProvisioningRelayProperties.class)
public class ProvisioningRelayConfig {

    @Bean
    public RestClient provisioningAuthServiceRestClient(
            @Value("${auth-service.base-url}") String baseUrl,
            @Value("${application.account-provisioning.connect-timeout:2s}") Duration connectTimeout,
            @Value("${application.account-provisioning.read-timeout:5s}") Duration readTimeout) {
        return restClient(baseUrl, connectTimeout, readTimeout);
    }

    @Bean
    public RestClient provisioningCandidateServiceRestClient(
            @Value("${candidate-service.base-url}") String baseUrl,
            @Value("${application.account-provisioning.connect-timeout:2s}") Duration connectTimeout,
            @Value("${application.account-provisioning.read-timeout:5s}") Duration readTimeout) {
        return restClient(baseUrl, connectTimeout, readTimeout);
    }

    @Bean
    @ConditionalOnProperty(name = "application.account-provisioning.relay.enabled", havingValue = "true")
    public ProvisioningRelayScheduler provisioningRelayScheduler(CandidateAccountProvisioningRelay relay,
                                                                 ProvisioningRelayProperties properties) {
        return new ProvisioningRelayScheduler(relay, properties);
    }

    private static RestClient restClient(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }
}
