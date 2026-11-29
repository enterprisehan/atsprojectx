package com.handigital.talenthiring.applicationservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * One RestClient per downstream service, each with its own connect and read
 * timeout so a slow or hung dependency can never block a request thread
 * indefinitely (configured in application.yaml). Same pattern as
 * offer-service's ExternalServiceClientConfig. No retries: a failed call fails
 * fast, and many of these calls are not idempotent.
 */
@Configuration
public class ExternalServiceClientConfig {

    @Bean
    public RestClient candidateServiceRestClient(
            @Value("${candidate-service.base-url}") String baseUrl,
            @Value("${candidate-service.connect-timeout}") Duration connectTimeout,
            @Value("${candidate-service.read-timeout}") Duration readTimeout) {
        return restClient(baseUrl, connectTimeout, readTimeout);
    }

    @Bean
    public RestClient jobServiceRestClient(
            @Value("${job-service.base-url}") String baseUrl,
            @Value("${job-service.connect-timeout}") Duration connectTimeout,
            @Value("${job-service.read-timeout}") Duration readTimeout) {
        return restClient(baseUrl, connectTimeout, readTimeout);
    }

    @Bean
    public RestClient authServiceRestClient(
            @Value("${auth-service.base-url}") String baseUrl,
            @Value("${auth-service.connect-timeout}") Duration connectTimeout,
            @Value("${auth-service.read-timeout}") Duration readTimeout) {
        return restClient(baseUrl, connectTimeout, readTimeout);
    }

    @Bean
    public RestClient documentServiceRestClient(
            @Value("${document-service.base-url}") String baseUrl,
            @Value("${document-service.connect-timeout}") Duration connectTimeout,
            @Value("${document-service.read-timeout}") Duration readTimeout) {
        return restClient(baseUrl, connectTimeout, readTimeout);
    }

    static RestClient restClient(String baseUrl, Duration connectTimeout, Duration readTimeout) {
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
}
