package com.handigital.talenthiring.offerservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * One RestClient per downstream service, each with its own connect/read
 * timeout so a slow dependency can never hang a request. Clients built on
 * these forward the caller's own JWT (see CurrentRequestTokenResolver) so each
 * service enforces its own tenant/permission checks — never a service account
 * and never another service's database. No retries: a failed call fails fast.
 */
@Configuration
public class ExternalServiceClientConfig {

    @Bean
    public RestClient applicationServiceRestClient(
            @Value("${application-service.base-url}") String baseUrl,
            @Value("${application-service.connect-timeout}") Duration connectTimeout,
            @Value("${application-service.read-timeout}") Duration readTimeout) {
        return restClient(baseUrl, connectTimeout, readTimeout);
    }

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
