package com.handigital.talenthiring.apigateway.discovery;

import com.handigital.talenthiring.apigateway.support.DiscoveryMode;
import com.handigital.talenthiring.apigateway.support.EurekaStub;
import com.handigital.talenthiring.apigateway.support.EurekaStub.Instance;
import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream;
import com.handigital.talenthiring.apigateway.support.TestIsolation;
import com.netflix.appinfo.InstanceInfo;
import com.netflix.discovery.EurekaClient;
import com.netflix.discovery.shared.Application;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.MethodMode;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Discovery-based routing against a registry the test controls entry by entry
 * ({@link EurekaStub}, re-fetched every second). Every Java route's allowlist
 * is its own stub's 127.0.0.1 port; the candidate route also allows a second
 * stub and a closed port. DECOY is a reachable stub no allowlist names: a
 * poisoned entry that pointed the gateway at it would show up as a request
 * there. The Java routes' static URLs point nowhere, so nothing can pass
 * through a static fallback.
 */
@TestPropertySource(properties = {
        TestIsolation.EUREKA_STUB_PROPERTY + "=true",
        "eureka.client.enabled=true",
        "gateway.discovery.enabled=true",
        "eureka.client.registry-fetch-interval-seconds=1",
        "eureka-registry.username=" + DiscoveryRoutingIntegrationTest.USERNAME
})
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class DiscoveryRoutingIntegrationTest extends GatewayIntegrationTest {

    static final String USERNAME = "test-registry-reader";
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private static final StubUpstream CANDIDATE_2 = StubUpstream.start("candidate-2");
    private static final StubUpstream DECOY = StubUpstream.start("decoy");
    private static final ServerSocket RESERVED_CLOSED_SOCKET = openSocket();
    private static final int CLOSED_PORT = RESERVED_CLOSED_SOCKET.getLocalPort();
    private static final EurekaStub REGISTRY = EurekaStub.start(USERNAME, PASSWORD).markGenerations();

    private static final Map<String, StubUpstream> ROUTES = Map.of(
            "auth", AUTH, "job", JOB, "candidate", CANDIDATE, "application", APPLICATION,
            "document", DOCUMENT, "interview", INTERVIEW, "offer", OFFER,
            "audit", AUDIT);

    private static ApplicationContext appContext;

    static {
        REGISTRY.registry(allValid());
    }

    @DynamicPropertySource
    static void discovery(DynamicPropertyRegistry registry) {
        registry.add("eureka.client.service-url.defaultZone", REGISTRY::zoneUrl);
        registry.add("eureka-registry.password", () -> PASSWORD);
        ROUTES.forEach((route, upstream) -> {
            registry.add("gateway.services." + route, () -> "http://127.0.0.1:9");
            registry.add("gateway.discovery.routes." + route + ".instances", () -> "candidate".equals(route)
                    ? "127.0.0.1:" + CANDIDATE.port() + ",127.0.0.1:" + CANDIDATE_2.port() + ",127.0.0.1:" + CLOSED_PORT
                    : "127.0.0.1:" + upstream.port());
        });
    }

    @Autowired
    void remember(ApplicationContext context) {
        appContext = context;
    }

    @AfterAll
    static void stopRegistry() {
        try {
            if (appContext != null) {
                appContext.getBean("eurekaClient", EurekaClient.class).shutdown();
            }
        } catch (Exception ignored) {
            // The context may already be closed.
        } finally {
            REGISTRY.close();
            appContext = null;
        }
    }

    @BeforeEach
    void allInstancesValid() throws InterruptedException {
        REGISTRY.rejectAll(false);
        serve(allValid());
        CANDIDATE_2.reset();
        DECOY.reset();
    }

    // ---------------------------------------------------------------- mapping

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "/api/v1/auth/me, auth",
            "/api/v1/users/7, auth",
            "/api/v1/jobs?size=5, job",
            "/api/v1/candidates/12, candidate",
            "/api/v1/applications/5d2a, application",
            "/api/v1/documents/7, document",
            "/api/v1/interviews, interview",
            "/api/v1/offers/my-offers, offer",
            "/api/v1/audit, audit"
    })
    void everyJavaRouteResolvesItsOwnServiceId(String pathAndQuery, String upstream) {
        assertThat(send("GET", pathAndQuery).statusCode()).isEqualTo(200);

        assertThat(upstreamsHit()).containsExactly(upstream);
        assertThat(ROUTES.get(upstream).onlyRequest().rawPathAndQuery()).isEqualTo(pathAndQuery);
        assertThat(ROUTES.get(upstream).onlyRequest().header("Host")).isEqualTo("localhost:" + gatewayPort);
    }

    @Test
    void theLegacyRouteIgnoresTheRegistry() throws InterruptedException {
        List<Instance> instances = new ArrayList<>(allValid());
        instances.add(Instance.up("legacy", "127.0.0.1", DECOY.port()));
        instances.add(Instance.up("legacy-api", "127.0.0.1", DECOY.port()));
        serve(instances);

        assertThat(send("GET", "/api/v1/careers/jobs").statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("legacy");
        assertThat(DECOY.requests()).isEmpty();
    }

    @Test
    void multipleValidInstancesShareTheRequests() throws InterruptedException {
        List<Instance> instances = new ArrayList<>(allValid());
        instances.add(Instance.up("candidate-service", "127.0.0.1", CANDIDATE_2.port()));
        serve(instances);

        for (int i = 0; i < 20; i++) {
            assertThat(send("GET", "/api/v1/candidates/" + i).statusCode()).isEqualTo(200);
        }

        assertThat(CANDIDATE.requests()).isNotEmpty();
        assertThat(CANDIDATE_2.requests()).isNotEmpty();
        assertThat(CANDIDATE.requests().size() + CANDIDATE_2.requests().size()).isEqualTo(20);
        assertThat(DECOY.requests()).isEmpty();
    }

    // ------------------------------------------------- missing / unavailable

    @Test
    void noRegisteredInstanceIsTheFixedJson502() throws InterruptedException {
        serve(without("candidate-service"));

        HttpResponse<String> response = send("GET", "/api/v1/candidates/12?size=5",
                Map.of("Cookie", "auth_access=secret-access", "Authorization", "Bearer secret-bearer"), null);

        assertUnavailable(response, "/api/v1/candidates/12");
        assertThat(upstreamsHit()).isEmpty();
        // Other routes are unaffected.
        assertThat(send("GET", "/api/v1/jobs").statusCode()).isEqualTo(200);
    }

    @Test
    void anInstanceThatRefusesConnectionsIsAFast502() throws InterruptedException {
        List<Instance> instances = new ArrayList<>(without("candidate-service"));
        instances.add(Instance.up("candidate-service", "127.0.0.1", CLOSED_PORT));
        serve(instances);

        long start = System.nanoTime();
        HttpResponse<String> response = send("GET", "/api/v1/candidates/12");

        assertUnavailable(response, "/api/v1/candidates/12");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    // ---------------------------------------------------------- the allowlist

    static Stream<Arguments> poisonedEntries() {
        Instance valid = Instance.up("candidate-service", "127.0.0.1", CANDIDATE.port());
        return Stream.of(
                Arguments.of("foreign host", valid.withHostName("evil.example")),
                Arguments.of("other spelling of the host", valid.withHostName("localhost")),
                Arguments.of("port not allowlisted", valid.withPort(DECOY.port())),
                Arguments.of("another route's address", valid.withPort(JOB.port())),
                Arguments.of("secure (https) instance", valid.asSecure()),
                Arguments.of("user info in the host", valid.withHostName("user:pw@127.0.0.1")),
                Arguments.of("path in the host", valid.withHostName("127.0.0.1/evil")),
                Arguments.of("port in the host", valid.withHostName("127.0.0.1:" + DECOY.port())),
                Arguments.of("fragment in the host", valid.withHostName("127.0.0.1#x")),
                Arguments.of("whitespace in the host", valid.withHostName("127.0.0.1 ")),
                Arguments.of("empty host", valid.withHostName("")),
                Arguments.of("IPv6 literal", valid.withHostName("[::1]")),
                Arguments.of("percent-encoded host", valid.withHostName("127.0.0.%31")),
                Arguments.of("DOWN", valid.withStatus("DOWN")),
                Arguments.of("OUT_OF_SERVICE", valid.withStatus("OUT_OF_SERVICE")),
                Arguments.of("STARTING", valid.withStatus("STARTING")),
                Arguments.of("registered under another application", valid.asApp("JOB-SERVICE")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("poisonedEntries")
    void aPoisonedEntryNeverReceivesARequest(String description, Instance poisoned) throws InterruptedException {
        List<Instance> instances = new ArrayList<>(without("candidate-service"));
        instances.add(poisoned);
        serve(instances);

        HttpResponse<String> response = send("POST", "/api/v1/candidates/12/notes",
                Map.of("Cookie", "auth_access=secret-access; auth_csrf=t", "X-CSRF-Token", "t",
                        "Authorization", "Bearer secret-bearer"), "{\"note\":\"secret\"}");

        assertUnavailable(response, "/api/v1/candidates/12/notes");
        assertThat(CANDIDATE.requests()).as(description).isEmpty();
        assertThat(CANDIDATE_2.requests()).as(description).isEmpty();
        assertThat(DECOY.requests()).as(description).isEmpty();
        assertThat(upstreamsHit()).as(description).isEmpty();
    }

    @Test
    void poisonedEntriesNextToAValidOneNeverWin() throws InterruptedException {
        List<Instance> instances = new ArrayList<>(allValid());
        poisonedEntries().map(arguments -> (Instance) arguments.get()[1]).forEach(instances::add);
        serve(instances);

        for (int i = 0; i < 20; i++) {
            assertThat(send("GET", "/api/v1/candidates/" + i).statusCode()).isEqualTo(200);
        }

        assertThat(CANDIDATE.requests()).hasSize(20);
        assertThat(DECOY.requests()).isEmpty();
        assertThat(CANDIDATE_2.requests()).isEmpty();
    }

    // A fresh context: the gateway logs a rejection at most once a minute per service and
    // reason, so an earlier test's identical rejection could otherwise suppress this one.
    @Test
    @DirtiesContext(methodMode = MethodMode.BEFORE_METHOD)
    void rejectionsAreLoggedWithoutRegistryData(CapturedOutput output) throws InterruptedException {
        List<Instance> instances = new ArrayList<>(without("candidate-service"));
        instances.add(Instance.up("candidate-service", "attacker-controlled.example", CANDIDATE.port()));
        serve(instances);

        assertThat(send("GET", "/api/v1/candidates/12").statusCode()).isEqualTo(502);

        assertThat(output.getAll())
                .contains("Ignored a discovered instance: service=candidate-service reason=")
                .doesNotContain("attacker-controlled.example");
    }

    @Test
    void csrfIsCheckedBeforeAnInstanceIsChosen() throws InterruptedException {
        serve(without("candidate-service"));

        HttpResponse<String> response = send("POST", "/api/v1/candidates",
                Map.of("Cookie", "auth_access=secret-access"), "{}");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(json(response).get("error").asString()).isEqualTo("CSRF_TOKEN_INVALID");
    }

    // ------------------------------------------------- staleness and recovery

    @Test
    void anInstanceThatDisappearsAndReturnsIsFollowedWithinAFetchInterval() throws InterruptedException {
        assertThat(send("GET", "/api/v1/candidates/1").statusCode()).isEqualTo(200);

        REGISTRY.registry(without("candidate-service"));
        Duration gone = awaitStatus("/api/v1/candidates/2", 502);

        REGISTRY.registry(allValid());
        Duration back = awaitStatus("/api/v1/candidates/3", 200);

        // No load-balancer cache: a registry change applies at the next fetch (1 s here).
        assertThat(gone).isLessThan(Duration.ofSeconds(5));
        assertThat(back).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void aRegistryOutageKeepsTheLastKnownInstances() throws InterruptedException {
        REGISTRY.rejectAll(true);
        // Two failed fetches: the client has kept its last registry through both.
        REGISTRY.awaitNextFetch(401, TIMEOUT);
        REGISTRY.awaitNextFetch(401, TIMEOUT);

        assertThat(send("GET", "/api/v1/candidates/12").statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("candidate");
    }

    // ---------------------------------------------------------------- helpers

    private static List<Instance> allValid() {
        return ROUTES.entrySet().stream()
                .map(route -> Instance.up(DiscoveryMode.SERVICE_IDS.get(route.getKey()), "127.0.0.1",
                        route.getValue().port()))
                .toList();
    }

    private static List<Instance> without(String serviceId) {
        return allValid().stream().filter(instance -> !instance.vipAddress().equals(serviceId)).toList();
    }

    /**
     * Serves the entries and waits until the gateway's Eureka client routes from exactly them.
     * Counting fetches cannot tell: a fetch answered just after the swap may have read the old
     * entries, and every refresh first merges a delta into the old registry (both generations
     * listed) before its full re-fetch replaces it. Only a full fetch of this registry, once
     * applied, lists this generation's marker alone.
     */
    private static void serve(List<Instance> instances) throws InterruptedException {
        long generation = REGISTRY.registry(instances);
        List<String> applied = List.of(EurekaStub.generationInstanceId(generation));
        EurekaClient client = appContext.getBean("eurekaClient", EurekaClient.class);
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Application marker = client.getApplication(EurekaStub.GENERATION_APP);
            if (marker != null && marker.getInstances().stream().map(InstanceInfo::getId).toList().equals(applied)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("The Eureka client did not apply registry generation " + generation
                + " within " + TIMEOUT);
    }

    private Duration awaitStatus(String path, int status) throws InterruptedException {
        long start = System.nanoTime();
        long deadline = start + TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (send("GET", path).statusCode() == status) {
                return Duration.ofNanos(System.nanoTime() - start);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("No " + status + " for " + path + " within " + TIMEOUT);
    }

    private static void assertUnavailable(HttpResponse<String> response, String path) {
        assertThat(response.statusCode()).isEqualTo(502);
        JsonNode body = json(response);
        assertThat(body.get("status").asInt()).isEqualTo(502);
        assertThat(body.get("error").asString()).isEqualTo("UPSTREAM_UNAVAILABLE");
        assertThat(body.get("message").asString()).isEqualTo("The service is unavailable. Please try again later.");
        assertThat(body.get("path").asString()).isEqualTo(path);
        assertThat(response.body()).doesNotContain("127.0.0.1", "localhost", "candidate-service", "eureka",
                String.valueOf(CANDIDATE.port()), String.valueOf(CLOSED_PORT), "secret");
    }

    private static ServerSocket openSocket() {
        try {
            return new ServerSocket(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @BeforeAll
    static void releaseReservedClosedPort() throws IOException {
        if (RESERVED_CLOSED_SOCKET != null && !RESERVED_CLOSED_SOCKET.isClosed()) {
            RESERVED_CLOSED_SOCKET.close();
        }
    }

    @AfterAll
    static void cleanUpReservedClosedPort() throws IOException {
        if (RESERVED_CLOSED_SOCKET != null && !RESERVED_CLOSED_SOCKET.isClosed()) {
            RESERVED_CLOSED_SOCKET.close();
        }
    }
}
