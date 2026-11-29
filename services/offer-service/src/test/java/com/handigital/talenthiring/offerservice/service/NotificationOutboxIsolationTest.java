package com.handigital.talenthiring.offerservice.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where notification delivery may and may not live.
 *
 * Step 10B: the creation-side code (outbox, reference, payload) has no HTTP,
 * scheduling, async or signing-key access at all.
 * Step 10C: delivery goes through exactly one HTTP client
 * (NotificationServiceClient) and one relay; neither renders, resolves secure
 * links, mints review tokens or touches Notification Service's database, and
 * the Notification Service URL comes only from configuration.
 */
@SpringBootTest
class NotificationOutboxIsolationTest {

    private static final Path MAIN = Path.of("src/main/java/com/handigital/talenthiring/offerservice");
    private static final List<String> STEP_10B_SOURCES = List.of(
            "service/OfferReviewLinkNotifications.java", "service/OfferCreationTransaction.java",
            "service/ReviewLinkReferences.java", "service/OfferNotificationPayloadGuard.java",
            "entity/OfferNotificationOutboxEvent.java", "entity/OfferReviewLinkRef.java",
            "repository/OfferNotificationOutboxRepository.java", "repository/OfferReviewLinkRefRepository.java");
    private static final List<String> STEP_10C_SOURCES = List.of(
            "client/NotificationServiceClient.java", "client/ClaimedNotificationEvent.java",
            "client/NotificationDeliveryResult.java", "service/NotificationOutboxStore.java",
            "service/OfferNotificationRelay.java", "service/NotificationRelayScheduler.java",
            "config/NotificationRelayConfig.java", "config/NotificationRelayProperties.java");

    @Autowired
    private ApplicationContext context;

    @Test
    void creationSideSources_containNoHttpRelaySchedulerAsyncOrPrivateKeyAccess() throws IOException {
        for (String file : STEP_10B_SOURCES) {
            String source = Files.readString(MAIN.resolve(file));
            for (String forbidden : List.of("RestClient", "RestTemplate", "WebClient", "HttpClient", "java.net",
                    "@Scheduled", "@Async", "TaskScheduler", "ServiceTokenIssuer", "ServiceTokenSigningKey",
                    "PrivateKey", "PublicOfferTokenService", "kafka")) {
                assertFalse(source.contains(forbidden), file + " uses " + forbidden);
            }
        }
    }

    @Test
    void deliverySources_neverResolveLinksMintReviewTokensRenderOrUseOtherClients() throws IOException {
        for (String file : STEP_10C_SOURCES) {
            // Code only: the Javadoc explains, by name, what these classes deliberately avoid.
            String source = Files.readAllLines(MAIN.resolve(file)).stream()
                    .filter(line -> !line.trim().startsWith("*") && !line.trim().startsWith("/*") && !line.trim().startsWith("//"))
                    .collect(java.util.stream.Collectors.joining(System.lineSeparator()));
            for (String forbidden : List.of("PublicOfferTokenService", "PublicOfferService", "SecureLinkResolver",
                    "OfferReviewLinkRef", "frontend.base-url", "/offers/review", "ServiceTokenSigningKey",
                    "PrivateKey", "Template", "JavaMailSender", "kafka", "ApplicationServiceClient",
                    "CandidateServiceClient", "JobServiceClient", "CurrentRequestTokenResolver", "@Scheduled",
                    "@EnableScheduling", "@Async")) {
                assertFalse(source.contains(forbidden), file + " uses " + forbidden);
            }
        }
    }

    @Test
    void onlyNotificationServiceClient_usesTheNotificationRestClient() throws IOException {
        assertTrue(List.of(context.getBeanNamesForType(RestClient.class)).contains("notificationServiceRestClient"));
        try (Stream<Path> files = Files.walk(MAIN)) {
            List<Path> users = files.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> read(f).contains("notificationServiceRestClient"))
                    .toList();
            assertEquals(List.of("NotificationRelayConfig.java", "NotificationServiceClient.java"),
                    users.stream().map(p -> p.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void notificationServiceUrl_comesOnlyFromConfiguration_andItsDatabaseIsNeverNamed() throws IOException {
        String yaml = Files.readString(Path.of("src/main/resources/application.yaml"));
        assertTrue(yaml.contains("base-url: ${NOTIFICATION_SERVICE_URL:}"), "no default host for Notification Service");
        assertFalse(yaml.contains("8089"));
        assertFalse(yaml.toLowerCase(Locale.ROOT).contains("notification_db"));
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String source = read(file);
                assertFalse(source.contains("notification_db"), file.toString());
                assertFalse(source.contains("localhost:8089") || source.contains("127.0.0.1:8089"), file.toString());
            }
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
