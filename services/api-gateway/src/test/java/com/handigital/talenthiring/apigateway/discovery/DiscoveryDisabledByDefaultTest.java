package com.handigital.talenthiring.apigateway.discovery;

import com.handigital.talenthiring.apigateway.config.DiscoveryModeGuard;
import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream;
import com.netflix.appinfo.ApplicationInfoManager;
import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.JdkClientHttpRequestFactoryBuilder;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.discovery.composite.CompositeDiscoveryClient;
import org.springframework.cloud.netflix.eureka.EurekaDiscoveryClient;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * With the shipped configuration (no EUREKA_CLIENT_ENABLED, no
 * GATEWAY_DISCOVERY_ENABLED) the gateway runs exactly as before the Eureka
 * dependencies were added: no Eureka client, no registry lookups, and every
 * route on its static {@code gateway.services.*} URL.
 */
class DiscoveryDisabledByDefaultTest extends GatewayIntegrationTest {

    private static final Map<String, StubUpstream> BY_NAME = Map.of(
            "auth", AUTH, "job", JOB, "candidate", CANDIDATE, "application", APPLICATION,
            "document", DOCUMENT, "interview", INTERVIEW, "offer", OFFER, "legacy", LEGACY,
            "ai", AI);

    @Autowired
    ApplicationContext context;

    /**
     * application.yaml alone, without the OS environment or system properties
     * (and without the test isolation overrides): what a native run gets.
     */
    @Test
    void applicationYamlKeepsDiscoveryOffAndNeverRegisters() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        new YamlPropertySourceLoader().load("application.yaml", new ClassPathResource("application.yaml"))
                .forEach(environment.getPropertySources()::addLast);

        assertThat(environment.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("eureka.client.register-with-eureka")).isEqualTo("false");
        assertThat(environment.getProperty("gateway.discovery.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("spring.http.clients.imperative.factory")).isEqualTo("jdk");
        // The static upstreams stay configured: they are the fallback, and the only mode for now.
        assertThat(environment.getProperty("gateway.services.candidate")).isEqualTo("http://localhost:8083");
        assertThatCode(() -> DiscoveryModeGuard.check(environment)).doesNotThrowAnyException();
    }

    @Test
    void noEurekaClientIsCreated() {
        assertThat(context.getBeansOfType(EurekaClient.class)).isEmpty();
        assertThat(context.getBeansOfType(ApplicationInfoManager.class)).isEmpty();
        assertThat(context.getBeansOfType(EurekaDiscoveryClient.class)).isEmpty();

        List<DiscoveryClient> delegates = context.getBeansOfType(CompositeDiscoveryClient.class).values().stream()
                .flatMap(composite -> composite.getDiscoveryClients().stream())
                .toList();
        assertThat(delegates).noneMatch(EurekaDiscoveryClient.class::isInstance);
        // No discovery routing: no resolver, no allowlist, every route on its static URL.
        assertThat(context.getBeansOfType(DiscoveredUpstreams.class)).isEmpty();
        assertThat(context.getBeansOfType(DiscoveryAllowlist.class)).isEmpty();
    }

    /**
     * httpclient5 arrives with the Eureka client. The proxy must not switch to
     * it, and the JDK client must still be allowed to send Host: Spring Cloud
     * Gateway grants that only when the configured factory is "jdk" (or unset
     * with no other client present, which is no longer the case).
     */
    @Test
    void proxyStillUsesTheJdkHttpClientAndMaySendHost() {
        assertThat(context.getBean(ClientHttpRequestFactoryBuilder.class))
                .isInstanceOf(JdkClientHttpRequestFactoryBuilder.class);
        assertThat(context.getEnvironment().getProperty("spring.http.clients.imperative.factory")).isEqualTo("jdk");
        assertThat(System.getProperty("jdk.httpclient.allowRestrictedHeaders")).contains("host");
    }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
            "GET, /api/v1/auth/me, auth",
            "GET, /api/v1/jobs?size=5, job",
            "GET, /api/v1/candidates/12, candidate",
            "GET, /api/v1/applications/5d2a, application",
            "GET, /api/v1/documents/7, document",
            "GET, /api/v1/interviews, interview",
            "GET, /api/v1/offers/my-offers, offer",
            "POST, /api/v1/ai/match, ai",
            "GET, /api/v1/careers/jobs, legacy"
    })
    void everyRouteStillUsesItsStaticUpstream(String method, String pathAndQuery, String upstream) {
        HttpResponse<String> response = send(method, pathAndQuery);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly(upstream);
        StubUpstream.RecordedRequest received = BY_NAME.get(upstream).onlyRequest();
        assertThat(received.rawPathAndQuery()).isEqualTo(pathAndQuery);
        assertThat(received.header("Host")).isEqualTo("localhost:" + gatewayPort);
    }
}
