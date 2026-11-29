package com.handigital.talenthiring.discoveryserver;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The registry-reader account is optional: unset, the server starts as before
 * and no reader exists; half set, it refuses to start without echoing a value.
 * Command-line arguments outrank the environment, so DISCOVERY_SERVER_* in the
 * shell cannot interfere.
 */
@ExtendWith(OutputCaptureExtension.class)
class RegistryReaderAccountStartupTest {

    private static final String CLIENT_PASSWORD = "client-" + UUID.randomUUID();
    private static final String DASHBOARD_PASSWORD = "dashboard-" + UUID.randomUUID();

    private static String[] arguments(String readerUsername, String readerPassword) {
        return new String[] {
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--discovery-server.security.client.username=client",
                "--discovery-server.security.client.password=" + CLIENT_PASSWORD,
                "--discovery-server.security.dashboard.username=admin",
                "--discovery-server.security.dashboard.password=" + DASHBOARD_PASSWORD,
                "--discovery-server.security.registry-reader.username=" + readerUsername,
                "--discovery-server.security.registry-reader.password=" + readerPassword};
    }

    @Test
    void withoutAReaderTheServerStartsAndNoReaderLoginExists() throws Exception {
        String guessedPassword = "reader-" + UUID.randomUUID();
        try (ConfigurableApplicationContext context =
                     SpringApplication.run(DiscoveryServerApplication.class, arguments("", ""))) {
            int port = Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

            for (String username : new String[] {"", "registry-reader", "gateway-reader"}) {
                HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                                URI.create("http://127.0.0.1:" + port + "/eureka/apps/"))
                        .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                                (username + ":" + guessedPassword).getBytes(StandardCharsets.UTF_8)))
                        .header("Accept", "application/json")
                        .timeout(Duration.ofSeconds(10))
                        .build(), HttpResponse.BodyHandlers.ofString());

                assertThat(response.statusCode()).as(username).isEqualTo(401);
            }
            // The client account is unaffected.
            HttpResponse<String> client = http.send(HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + port + "/eureka/apps/"))
                    .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                            ("client:" + CLIENT_PASSWORD).getBytes(StandardCharsets.UTF_8)))
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertThat(client.statusCode()).isEqualTo(200);
        }
    }

    @Test
    void readerWithoutPasswordRefusesToStart() {
        assertThatThrownBy(() -> SpringApplication.run(DiscoveryServerApplication.class,
                arguments("gateway-reader", "")))
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DISCOVERY_SERVER_REGISTRY_READER_PASSWORD must be set");
    }

    @Test
    void readerPasswordWithoutUsernameRefusesToStartWithoutLoggingIt(CapturedOutput output) {
        String readerPassword = "reader-" + UUID.randomUUID();

        assertThatThrownBy(() -> SpringApplication.run(DiscoveryServerApplication.class,
                arguments("", readerPassword)))
                .rootCause()
                .hasMessageContaining("DISCOVERY_SERVER_REGISTRY_READER_USERNAME must be set")
                .hasMessageNotContaining(readerPassword);

        assertThat(output.getAll()).doesNotContain(readerPassword, CLIENT_PASSWORD, DASHBOARD_PASSWORD);
    }
}
