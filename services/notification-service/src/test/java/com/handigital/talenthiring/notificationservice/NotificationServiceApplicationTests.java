package com.handigital.talenthiring.notificationservice;

import com.handigital.talenthiring.notificationservice.provider.ChannelProvider;
import com.handigital.talenthiring.notificationservice.provider.LoggingProvider;
import com.handigital.talenthiring.notificationservice.template.ClasspathTemplateCatalog;
import com.handigital.talenthiring.notificationservice.template.TemplateCatalog;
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

/**
 * Foundation smoke test: the full context starts against the Testcontainers
 * PostgreSQL database (see TestDatabaseIsolation), Flyway is pointed at the
 * migration directory, and the health probe answers without a token.
 */
@SpringBootTest
@AutoConfigureMockMvc
class NotificationServiceApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Environment environment;

    @Autowired
    private Flyway flyway;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ChannelProvider channelProvider;

    @Autowired
    private TemplateCatalog templateCatalog;

    @Test
    void contextLoads_againstIsolatedTestDatabase() {
        String url = environment.getProperty("spring.datasource.url");

        assertTrue(url != null && url.startsWith("jdbc:tc:postgresql:17-alpine:///notification_test_db"),
                "Tests must run against the Testcontainers database, was: " + url);
        assertEquals("org.testcontainers.jdbc.ContainerDatabaseDriver",
                environment.getProperty("spring.datasource.driver-class-name"));
    }

    @Test
    void liveConnection_isTheTestcontainersDatabase_neverLocalNotificationDb() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("select current_database()")) {

            String physicalUrl = connection.getMetaData().getURL();
            assertFalse(physicalUrl.contains(":5432/notification_db"),
                    "Test connection reached the developer database: " + physicalUrl);
            assertFalse(physicalUrl.endsWith("/notification_db") || physicalUrl.contains("/notification_db?"),
                    "Test connection reached the developer database: " + physicalUrl);

            assertTrue(resultSet.next());
            assertEquals("notification_test_db", resultSet.getString(1));
        }
    }

    @Test
    void jvmTimezone_isAsiaKolkata() {
        // Set by maven-surefire-plugin; PostgreSQL rejects the legacy Asia/Calcutta alias.
        assertEquals("Asia/Kolkata", TimeZone.getDefault().getID());
    }

    @Test
    void flyway_isConfiguredForTheMigrationDirectory() {
        assertEquals(1, flyway.getConfiguration().getLocations().length);
        assertEquals("classpath:db/migration", flyway.getConfiguration().getLocations()[0].getDescriptor());
    }

    @Test
    void applicationYaml_selectsTheLoggingProvider() {
        assertEquals("logging", environment.getProperty("notification.provider"));
        assertTrue(channelProvider instanceof LoggingProvider);
    }

    @Test
    void templateFoundation_isWired_andShipsOnlyTheProductionTemplates() {
        assertEquals(2, ((ClasspathTemplateCatalog) templateCatalog).size());
        assertEquals(1, templateCatalog.find(null, "OFFER_REVIEW_LINK", "en").size());
        assertEquals(1, templateCatalog.find(null, "CANDIDATE_ACTIVATION", "en").size());
        assertEquals("en", environment.getProperty("notification.templates.default-locale"));
    }

    @Test
    void actuatorHealth_isPublicAndUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
