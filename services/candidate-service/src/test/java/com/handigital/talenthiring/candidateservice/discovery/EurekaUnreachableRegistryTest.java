package com.handigital.talenthiring.candidateservice.discovery;

import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import com.handigital.talenthiring.candidateservice.security.JwtTestHelper;
import com.handigital.talenthiring.candidateservice.testsupport.EurekaStub;
import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Registry unreachable (127.0.0.1:9 refuses connections): the service still
 * starts, stays healthy and keeps serving its API with both security chains intact
 * (no startup or runtime dependency on Eureka), and the Eureka client's error log,
 * which prints its endpoint URL, shows no credentials, because they are a header
 * and never part of that URL.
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
    private static ApplicationContext appContext;

    static {
        System.setProperty("test.eureka-unreachable.password", PASSWORD);
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    CandidateRepository candidateRepository;

    @Autowired
    void setContext(ApplicationContext context) {
        appContext = context;
    }

    @AfterAll
    static void stopClient() {
        try {
            if (appContext != null) {
                try {
                    appContext.getBean(EurekaClient.class).shutdown();
                } catch (Exception ignored) {
                }
            }
        } finally {
            System.clearProperty("test.eureka-unreachable.password");
            appContext = null;
        }
    }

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
    void publicApiChainRequiresJwtAndAcceptsStaff(CapturedOutput output) throws Exception {
        awaitRegistryError(output);

        Candidate candidate = new Candidate();
        candidate.setTenantId("tenant-unreachable");
        candidate.setName("Unreachable Registry Candidate");
        candidate.setEmail("unreachable@example.com");
        candidate.setMobile("9998887776");
        candidate.setClient("Acme");
        candidate.setCurrentCtc("15 LPA");
        candidate = candidateRepository.save(candidate);

        String staffToken = JwtTestHelper.createRecruiterToken("tenant-unreachable", "recruiter1");

        // Authenticated with staff JWT: 200 OK
        mockMvc.perform(get("/api/v1/candidates/{id}", candidate.getId())
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.id").value(candidate.getId()));

        // Anonymous: 401 Unauthorized
        mockMvc.perform(get("/api/v1/candidates/{id}", candidate.getId()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void internalAccountContactChainRequiresServiceTokenAndRejectsStaffJwt(CapturedOutput output) throws Exception {
        awaitRegistryError(output);

        String internalPath = "/internal/v1/candidates/1/account-contact";
        String staffToken = JwtTestHelper.createRecruiterToken("tenant-unreachable", "recruiter1");

        // Anonymous: 401 AUTH_ERROR from internal security chain
        mockMvc.perform(get(internalPath))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));

        // Staff JWT: 401 AUTH_ERROR - cannot bypass internal service-token chain
        mockMvc.perform(get(internalPath).header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    /** Waits until the Eureka client has actually tried, and failed, to reach the registry. */
    private static void awaitRegistryError(CapturedOutput output) throws InterruptedException {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (!output.getAll().contains("serviceUrl='http://127.0.0.1:9/eureka/") && System.nanoTime() < deadline) {
            Thread.sleep(200);
        }
    }
}
