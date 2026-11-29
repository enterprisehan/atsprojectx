package com.handigital.talenthiring.offerservice.discovery;

import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import com.handigital.talenthiring.offerservice.testsupport.EurekaStub;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Registry unreachable (127.0.0.1:9 refuses connections): the service still
 * starts, stays healthy and keeps serving its API with its usual security (no
 * startup or runtime dependency on Eureka), and the Eureka client's error log,
 * which prints its endpoint URL, shows no credentials, because they are a header
 * and never part of that URL.
 *
 * <p>offer-service forks a fresh JVM per test class (reuseForks=false), and
 * this class's Eureka-enabled context is also closed when it ends
 * ({@code @DirtiesContext}), so its Eureka client shuts down with it.
 */
@SpringBootTest(properties = {
        "test-support.eureka-stub=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:9/eureka/",
        "eureka-registry.username=" + EurekaUnreachableRegistryTest.USERNAME,
        "eureka-registry.password=${test.eureka-unreachable.password}"
})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class EurekaUnreachableRegistryTest {

    static final String USERNAME = "test-registry-client";
    private static final String PASSWORD = "pw-" + UUID.randomUUID();

    static {
        System.setProperty("test.eureka-unreachable.password", PASSWORD);
    }

    @Autowired
    MockMvc mockMvc;

    @Test
    void startsHealthyAndLogsTheEndpointWithoutCredentials(CapturedOutput output) throws Exception {
        awaitRegistryError(output);

        // The Netflix client's INFO error log prints the endpoint's full service URL: with
        // user info in defaultZone, the password would appear right here.
        assertThat(output.getAll())
                .contains("Request execution error. endpoint=")
                .contains("serviceUrl='http://127.0.0.1:9/eureka/")
                .doesNotContain(PASSWORD)
                .doesNotContain(EurekaStub.basic(USERNAME, PASSWORD).substring("Basic ".length()));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void apiStillServesStaffAndStillRejectsAnonymousCallers(CapturedOutput output) throws Exception {
        awaitRegistryError(output);
        String staff = TestJwtIssuer.accessToken(101, "hr.user", "HR_MANAGER", "tenant-a", Set.of("offer.view"));

        mockMvc.perform(get("/api/v1/offers").header("Authorization", "Bearer " + staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"));

        mockMvc.perform(get("/api/v1/offers"))
                .andExpect(status().isUnauthorized());
    }

    /** Waits until the Eureka client has actually tried, and failed, to reach the registry. */
    private static void awaitRegistryError(CapturedOutput output) throws InterruptedException {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (!output.getAll().contains("Request execution error") && System.nanoTime() < deadline) {
            Thread.sleep(200);
        }
    }
}
