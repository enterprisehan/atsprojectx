package com.handigital.talenthiring.candidateservice.discovery;

import com.handigital.talenthiring.candidateservice.testsupport.EurekaStub;
import com.netflix.appinfo.ApplicationInfoManager;
import com.netflix.appinfo.InstanceInfo.InstanceStatus;
import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cloud.client.discovery.health.DiscoveryClientHealthIndicator;
import org.springframework.cloud.client.discovery.health.DiscoveryCompositeHealthContributor;
import org.springframework.cloud.netflix.eureka.EurekaClientConfigBean;
import org.springframework.cloud.netflix.eureka.EurekaHealthIndicator;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The real Eureka client, as configured for Docker (EurekaRegistryClientConfig),
 * against {@link EurekaStub}: it registers as CANDIDATE-SERVICE at
 * candidate-service:8083 with the client account as a Basic header, renews,
 * survives rejected credentials without touching this service's health, never
 * logs the password, and deregisters on shutdown.
 */
@SpringBootTest(properties = {
        "test-support.eureka-stub=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:${test.eureka-registration.port}/eureka/",
        "eureka-registry.username=" + EurekaRegistrationIntegrationTest.USERNAME,
        "eureka-registry.password=${test.eureka-registration.password}",
        "eureka.instance.hostname=candidate-service",
        "eureka.instance.lease-renewal-interval-in-seconds=1"
})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext
class EurekaRegistrationIntegrationTest {

    static final String USERNAME = "test-registry-client";
    /** Random per run: no password is written in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final String APP_PATH = "/eureka/apps/CANDIDATE-SERVICE";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static final EurekaStub STUB = EurekaStub.start(USERNAME, PASSWORD);
    private static ApplicationContext appContext;

    static {
        // Read by the placeholders above, before the context (and TestDatabaseIsolation) start.
        System.setProperty("test.eureka-registration.port", String.valueOf(STUB.port()));
        System.setProperty("test.eureka-registration.password", PASSWORD);
    }

    @Autowired
    ApplicationContext context;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ApplicationInfoManager applicationInfoManager;

    @Autowired
    void setContext(ApplicationContext context) {
        this.context = context;
        appContext = context;
    }

    @AfterAll
    static void stopStub() {
        try {
            if (appContext != null) {
                try {
                    appContext.getBean(EurekaClient.class).shutdown();
                } catch (Exception ignored) {
                }
            }
        } finally {
            try {
                STUB.close();
            } finally {
                System.clearProperty("test.eureka-registration.port");
                System.clearProperty("test.eureka-registration.password");
                appContext = null;
            }
        }
    }

    @Test
    @Order(1)
    void registersWithTheClientAccountAndAReachableAddress() throws Exception {
        EurekaStub.Request registration = STUB.await(
                r -> r.method().equals("POST") && r.path().equals(APP_PATH) && r.status() == 204, TIMEOUT);

        assertThat(registration.authorization()).isEqualTo(EurekaStub.basic(USERNAME, PASSWORD));
        assertThat(registration.body())
                .contains("\"app\":\"CANDIDATE-SERVICE\"")
                .contains("\"hostName\":\"candidate-service\"")
                .contains("\"instanceId\":\"candidate-service:")
                .contains("\"port\":{\"$\":8083")
                .doesNotContain(PASSWORD);
        // The service URL the client resolves (and logs on errors) carries no credentials.
        String zone = context.getBean(EurekaClientConfigBean.class).getServiceUrl().get("defaultZone");
        assertThat(zone).isEqualTo("http://127.0.0.1:" + STUB.port() + "/eureka/").doesNotContain("@");
    }

    @Test
    @Order(2)
    void sendsHeartbeatsWithTheClientAccount() throws Exception {
        String instancePath = APP_PATH + "/" + applicationInfoManager.getInfo().getInstanceId();

        EurekaStub.Request heartbeat = STUB.await(
                r -> r.method().equals("PUT") && r.path().equals(instancePath) && r.status() == 200, TIMEOUT);

        assertThat(heartbeat.authorization()).isEqualTo(EurekaStub.basic(USERNAME, PASSWORD));
    }

    @Test
    @Order(3)
    void registryStateAndRejectedCredentialsNeverChangeHealth() throws Exception {
        assertThat(context.getBeansOfType(EurekaHealthIndicator.class)).isEmpty();
        assertThat(context.getBeansOfType(DiscoveryClientHealthIndicator.class)).isEmpty();
        assertThat(context.getBeansOfType(DiscoveryCompositeHealthContributor.class)).isEmpty();

        STUB.rejectAll(true);
        // A status change re-registers at once; the stub now answers 401 as for wrong credentials.
        applicationInfoManager.setInstanceStatus(InstanceStatus.OUT_OF_SERVICE);
        STUB.await(r -> r.method().equals("POST") && r.status() == 401, TIMEOUT);

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        STUB.rejectAll(false);
        applicationInfoManager.setInstanceStatus(InstanceStatus.UP);
    }

    @Test
    @Order(4)
    void credentialsNeverAppearInLogs(CapturedOutput output) {
        assertThat(output.getAll())
                .doesNotContain(PASSWORD)
                .doesNotContain(EurekaStub.basic(USERNAME, PASSWORD).substring("Basic ".length()));
    }

    @Test
    @Order(5)
    @DirtiesContext
    void deregistersOnGracefulShutdown() throws Exception {
        String instancePath = APP_PATH + "/" + applicationInfoManager.getInfo().getInstanceId();

        // What a graceful context close runs: the EurekaClient bean's destroy method
        // (@Bean(destroyMethod = "shutdown") in Spring Cloud's EurekaClientAutoConfiguration).
        // Closing the test's cached context itself is not allowed; @DirtiesContext drops it.
        context.getBean(EurekaClient.class).shutdown();

        EurekaStub.Request cancel = STUB.await(
                r -> r.method().equals("DELETE") && r.path().equals(instancePath), TIMEOUT);
        assertThat(cancel.authorization()).isEqualTo(EurekaStub.basic(USERNAME, PASSWORD));
        assertThat(cancel.status()).isEqualTo(200);

        // Shutdown stops every Eureka client thread. In this shared test JVM that also
        // shows no earlier Eureka-enabled test class left a client running.
        assertNoEurekaClientThreads(TIMEOUT);
    }

    /** The Eureka client names its threads DiscoveryClient-* (eureka-client 2.0.6). */
    static void assertNoEurekaClientThreads(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        List<String> alive = eurekaClientThreads();
        while (!alive.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(100);
            alive = eurekaClientThreads();
        }
        assertThat(alive).as("live Eureka client threads").isEmpty();
    }

    private static List<String> eurekaClientThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(Thread::isAlive)
                .map(Thread::getName)
                .filter(name -> name.startsWith("DiscoveryClient-"))
                .toList();
    }
}
