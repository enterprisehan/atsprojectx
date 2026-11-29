package com.handigital.talenthiring.auditservice;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AuditServiceApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Environment environment;

    @Autowired
    private Flyway flyway;

    @Autowired
    private DataSource dataSource;

    @Test
    void contextLoads_againstIsolatedTestDatabase() {
        String url = environment.getProperty("spring.datasource.url");
        assertTrue(url != null && url.startsWith("jdbc:tc:postgresql:17-alpine:///audit_test_db"),
                "Tests must run against the Testcontainers database, was: " + url);
        assertEquals("org.testcontainers.jdbc.ContainerDatabaseDriver",
                environment.getProperty("spring.datasource.driver-class-name"));
    }

    @Test
    void liveConnection_isTheTestcontainersDatabase() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("select current_database()")) {

            String physicalUrl = connection.getMetaData().getURL();
            assertFalse(physicalUrl.contains(":5432/audit_db"),
                    "Test connection reached the developer database: " + physicalUrl);

            assertTrue(resultSet.next());
            assertEquals("audit_test_db", resultSet.getString(1));
        }
    }

    @Test
    void jvmTimezone_isAsiaKolkata() {
        assertEquals("Asia/Kolkata", TimeZone.getDefault().getID());
    }

    @Test
    void flyway_isConfiguredForTheMigrationDirectory() {
        assertEquals(1, flyway.getConfiguration().getLocations().length);
        assertEquals("classpath:db/migration", flyway.getConfiguration().getLocations()[0].getDescriptor());
    }

    @Test
    void healthProbe_answersWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
