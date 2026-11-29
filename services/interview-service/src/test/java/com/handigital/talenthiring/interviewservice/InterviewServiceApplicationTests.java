package com.handigital.talenthiring.interviewservice;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Foundation smoke test: the full context starts against the Testcontainers
 * PostgreSQL database (see TestDatabaseIsolation), Flyway runs against it, and
 * the public health probe answers without a token.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InterviewServiceApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Environment environment;

    @Autowired
    private Flyway flyway;

    @Test
    void contextLoads_againstIsolatedTestDatabase() {
        String url = environment.getProperty("spring.datasource.url");

        assertTrue(url != null && url.startsWith("jdbc:tc:postgresql:17-alpine:"),
                "Tests must run against the Testcontainers database, was: " + url);
        assertEquals("http://127.0.0.1:9", environment.getProperty("auth-service.base-url"));
        assertEquals("http://127.0.0.1:9", environment.getProperty("job-service.base-url"));
        assertEquals("http://127.0.0.1:9", environment.getProperty("candidate-service.base-url"));
        assertEquals("http://127.0.0.1:9", environment.getProperty("application-service.base-url"));
        assertEquals("http://127.0.0.1:9", environment.getProperty("document-service.base-url"));
    }

    @Test
    void flyway_isConfiguredForTheMigrationDirectory() {
        assertEquals(1, flyway.getConfiguration().getLocations().length);
        assertEquals("classpath:db/migration", flyway.getConfiguration().getLocations()[0].getDescriptor());
    }

    @Test
    void actuatorHealth_isPublicAndUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
