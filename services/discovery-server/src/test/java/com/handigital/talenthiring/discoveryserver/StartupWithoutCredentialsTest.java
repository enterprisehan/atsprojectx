package com.handigital.talenthiring.discoveryserver;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The real application refuses to start without its accounts, and never invents a password. */
@ExtendWith(OutputCaptureExtension.class)
class StartupWithoutCredentialsTest {

    @Test
    void refusesToStartWithoutCredentials(CapturedOutput output) {
        // Command-line arguments outrank the environment, so DISCOVERY_SERVER_* in the shell cannot interfere.
        assertThatThrownBy(() -> SpringApplication.run(DiscoveryServerApplication.class,
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--discovery-server.security.client.username=",
                "--discovery-server.security.client.password=",
                "--discovery-server.security.dashboard.username=",
                "--discovery-server.security.dashboard.password="))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause()
                .hasMessageContaining("there are no defaults")
                .hasMessageContaining("DISCOVERY_SERVER_CLIENT_PASSWORD must be set")
                .hasMessageContaining("DISCOVERY_SERVER_DASHBOARD_PASSWORD must be set");

        assertThat(output.getAll()).doesNotContain("Using generated security password");
    }

    @Test
    void refusesWeakPasswordWithoutLoggingIt(CapturedOutput output) {
        String weakPassword = "w".repeat(15);

        assertThatThrownBy(() -> SpringApplication.run(DiscoveryServerApplication.class,
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--discovery-server.security.client.username=client",
                "--discovery-server.security.client.password=" + weakPassword,
                "--discovery-server.security.dashboard.username=admin",
                "--discovery-server.security.dashboard.password=" + "d".repeat(20)))
                .rootCause()
                .hasMessageContaining("DISCOVERY_SERVER_CLIENT_PASSWORD must be at least 16 characters");

        assertThat(output.getAll()).doesNotContain(weakPassword);
    }
}
