package com.handigital.talenthiring.offerservice.exception;

import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;
import java.util.UUID;

import static com.handigital.talenthiring.offerservice.testsupport.ExternalErrorProbeController.APPLICATION_PATH;
import static com.handigital.talenthiring.offerservice.testsupport.ExternalErrorProbeController.THROW_PATH;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * External-service failures reach API callers only as the existing error
 * envelope and codes — no URLs, hosts, downstream bodies or stack traces.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ExternalServiceErrorMappingTest {

    @Autowired
    private MockMvc mockMvc;

    private static String bearer() {
        return "Bearer " + TestJwtIssuer.accessToken(1, "recruiter", "RECRUITER", "tenant-a", Set.of("offer.view"));
    }

    @ParameterizedTest
    @CsvSource({
            "not-found,       404, NOT_FOUND",
            "unauthorized,    401, AUTH_ERROR",
            "forbidden,       403, PERMISSION_DENIED",
            "tenant-mismatch, 403, PERMISSION_DENIED",
            "unavailable,     503, SERVICE_UNAVAILABLE",
            "invalid,         503, SERVICE_UNAVAILABLE"
    })
    void externalExceptions_mapToExistingCodes_withoutLeakingDetails(String kind, int status, String error)
            throws Exception {
        mockMvc.perform(get(THROW_PATH, kind).header("Authorization", bearer()))
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.error").value(error))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(content().string(not(containsString("internal-host"))))
                .andExpect(content().string(not(containsString("8084"))))
                .andExpect(content().string(not(containsString("I/O error"))))
                .andExpect(content().string(not(containsString("application-service"))));
    }

    @Test
    void notFound_namesOnlyTheResourceTheCallerAskedFor() throws Exception {
        mockMvc.perform(get(THROW_PATH, "not-found").header("Authorization", bearer()))
                .andExpect(jsonPath("$.message").value("Application 123 was not found."));
    }

    @Test
    void realWiredClient_againstUnreachableTestUrl_returns503_withoutLeakingTheUrl() throws Exception {
        // TestDatabaseIsolation points application-service.base-url at 127.0.0.1:9.
        mockMvc.perform(get(APPLICATION_PATH, UUID.randomUUID()).header("Authorization", bearer()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_UNAVAILABLE"))
                .andExpect(content().string(not(containsString("127.0.0.1"))))
                .andExpect(content().string(not(containsString("localhost"))));
    }
}
