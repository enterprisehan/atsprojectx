package com.handigital.talenthiring.authservice.discovery;

import com.handigital.talenthiring.authservice.testsupport.EurekaStub;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Registry unreachable (127.0.0.1:9 refuses connections): the service still
 * starts and stays healthy (no startup dependency on Eureka), and the Eureka
 * client's error log, which prints its endpoint URL, shows no credentials,
 * because they are a header and never part of that URL.
 *
 * <p>auth-service runs its test classes in one shared JVM (no reuseForks=false), so
 * this class's Eureka-enabled context is closed when it ends ({@code @DirtiesContext})
 * instead of staying in Spring's context cache with a live Eureka client.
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
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (!output.getAll().contains("Request execution error") && System.nanoTime() < deadline) {
            Thread.sleep(200);
        }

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
}
