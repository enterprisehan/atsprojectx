package com.handigital.talenthiring.apigateway.discovery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class DiscoveryRoutingPropertiesTest {

    private static Map<String, DiscoveryRoutingProperties.Route> valid() {
        Map<String, DiscoveryRoutingProperties.Route> routes = new LinkedHashMap<>();
        DiscoveryRoutingProperties.JAVA_ROUTES.forEach(route -> routes.put(route,
                new DiscoveryRoutingProperties.Route(route + "-service", List.of(route + "-service:8080"))));
        return routes;
    }

    private static List<String> problems(Map<String, DiscoveryRoutingProperties.Route> routes) {
        return new DiscoveryRoutingProperties(true, routes).problems();
    }

    @Test
    void theShippedAllowlistIsCompleteAndNamesTheComposeServices() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        new YamlPropertySourceLoader().load("application.yaml", new ClassPathResource("application.yaml"))
                .forEach(environment.getPropertySources()::addLast);
        Map<String, DiscoveryRoutingProperties.Route> routes = Binder.get(environment)
                .bind("gateway.discovery.routes", Bindable.mapOf(String.class, DiscoveryRoutingProperties.Route.class))
                .get();

        assertThat(problems(routes)).isEmpty();
        assertThat(routes).doesNotContainKey("legacy");
        Map<String, String> expected = Map.of(
                "auth", "auth-service:8081", "job", "job-service:8082", "candidate", "candidate-service:8083",
                "application", "application-service:8084", "document", "document-service:8085",
                "interview", "interview-service:8086", "offer", "offer-service:8087", "audit", "audit-service:8092");
        expected.forEach((route, instance) -> {
            assertThat(routes.get(route).serviceId()).as(route).isEqualTo(route + "-service");
            assertThat(routes.get(route).instances()).as(route).containsExactly(instance);
        });
    }

    @Test
    void aCompleteAllowlistHasNoProblems() {
        assertThat(problems(valid())).isEmpty();
        assertThat(new DiscoveryRoutingProperties(true, valid()).allowlist().forRoute("offer")).isPresent();
    }

    @Test
    void missingRoutesAreNamed() {
        Map<String, DiscoveryRoutingProperties.Route> routes = valid();
        routes.remove("offer");

        assertThat(problems(routes)).containsExactly(
                "gateway.discovery.routes.offer is missing: every Java route needs a service-id and instances");
        assertThat(problems(null)).hasSize(DiscoveryRoutingProperties.JAVA_ROUTES.size());
    }

    @Test
    void legacyAndUnknownRoutesAreRejected() {
        Map<String, DiscoveryRoutingProperties.Route> routes = valid();
        routes.put("legacy", new DiscoveryRoutingProperties.Route("legacy-api", List.of("legacy-api:8000")));
        routes.put("ai", new DiscoveryRoutingProperties.Route("ai-service", List.of("ai-service:8088")));
        routes.put("notification", new DiscoveryRoutingProperties.Route("notification-service",
                List.of("notification-service:8089")));

        assertThat(problems(routes)).containsExactlyInAnyOrder(
                "gateway.discovery.routes.legacy is not a discoverable route (legacy stays on gateway.services.legacy)",
                "gateway.discovery.routes.ai is not a discoverable route (ai stays on gateway.services.ai)",
                "gateway.discovery.routes.notification is not a discoverable route");
    }

    @Test
    void emptyOrMissingInstancesAreRejected() {
        Map<String, DiscoveryRoutingProperties.Route> routes = valid();
        routes.put("job", new DiscoveryRoutingProperties.Route("job-service", List.of()));
        routes.put("auth", new DiscoveryRoutingProperties.Route("auth-service", null));

        assertThat(problems(routes)).containsExactlyInAnyOrder(
                "gateway.discovery.routes.job.instances must list at least one host:port",
                "gateway.discovery.routes.auth.instances must list at least one host:port");
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://job-service:8082", "job-service", "job-service:", ":8082", "job-service:0",
            "job-service:65536", "job-service:08082", "job-service:+82", "user@job-service:8082", "job-service:8082/x",
            "job_service:8082", "-job:8082", "[::1]:8082", "job service:8082", "job-service:8082:1", ""})
    void malformedInstancesAreRejectedWithoutEchoingThem(String instance) {
        Map<String, DiscoveryRoutingProperties.Route> routes = valid();
        routes.put("job", new DiscoveryRoutingProperties.Route("job-service", List.of("job-service:8082", instance)));

        List<String> problems = problems(routes);

        assertThat(problems).containsExactly("gateway.discovery.routes.job.instances[1] must be host:port (a host "
                + "name or IPv4 address and a port; no scheme, user info or path)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "job service", "job_service", "-job", "job/x", "job:x"})
    void invalidServiceIdsAreRejected(String serviceId) {
        Map<String, DiscoveryRoutingProperties.Route> routes = valid();
        routes.put("job", new DiscoveryRoutingProperties.Route(serviceId, List.of("job-service:8082")));

        assertThat(problems(routes)).containsExactly(
                "gateway.discovery.routes.job.service-id must be a service name (letters, digits, inner hyphens)");
    }

    @Test
    void twoRoutesMayNotShareAServiceId() {
        Map<String, DiscoveryRoutingProperties.Route> routes = valid();
        routes.put("job", new DiscoveryRoutingProperties.Route("AUTH-SERVICE", List.of("auth-service:8080")));

        assertThat(problems(routes)).containsExactly(
                "gateway.discovery.routes.job.service-id must differ from gateway.discovery.routes.auth.service-id");
    }

    @Test
    void allowlistFailsClosedNamingEveryProblem() {
        Map<String, DiscoveryRoutingProperties.Route> routes = valid();
        routes.put("job", new DiscoveryRoutingProperties.Route("job-service", List.of("http://secret-host:1")));

        assertThatIllegalStateException()
                .isThrownBy(() -> new DiscoveryRoutingProperties(true, routes).allowlist())
                .withMessageContaining("gateway.discovery.routes.job.instances[0]")
                .withMessageNotContaining("secret-host");
    }

    @ParameterizedTest
    @ValueSource(strings = {"candidate-service:8083", "Candidate-Service:8083", "10.213.80.5:8083", "a:1",
            "svc.namespace.svc.cluster.local:65535"})
    void hostPortAcceptsHostNamesAndIpv4(String value) {
        assertThat(HostPort.parse(value)).isPresent();
        assertThat(HostPort.parse(value).get().host()).isLowerCase();
    }
}
