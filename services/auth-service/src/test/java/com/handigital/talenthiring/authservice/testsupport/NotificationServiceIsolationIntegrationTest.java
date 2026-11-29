package com.handigital.talenthiring.authservice.testsupport;

import com.handigital.talenthiring.authservice.service.NotificationRelayScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The full application context, deliberately configured with an external
 * notification-service URL and no opt-in: the test isolation still points the real
 * notification-service RestClient at the discard port, so a call is refused by
 * 127.0.0.1:9 and never leaves the machine, and no relay scheduler runs.
 */
@SpringBootTest(properties = {
        "notification-service.base-url=http://notification.example.invalid:8089",
        "auth.notification-outbox.relay.enabled=true"
})
class NotificationServiceIsolationIntegrationTest {

    @Autowired
    Environment environment;

    @Autowired
    ApplicationContext context;

    @Autowired
    @Qualifier("notificationServiceRestClient")
    RestClient notificationServiceRestClient;

    @Test
    void theConfiguredExternalUrlIsReplacedByTheDiscardPort() {
        assertThat(environment.getProperty("notification-service.base-url")).isEqualTo("http://127.0.0.1:9");
    }

    @Test
    void theRealClientCannotReachAnExternalNotificationService() {
        assertThatThrownBy(() -> notificationServiceRestClient.get().uri("/probe").retrieve().toBodilessEntity())
                .isInstanceOf(ResourceAccessException.class)
                .hasMessageContaining("http://127.0.0.1:9/probe")
                .hasMessageNotContaining("example.invalid")
                .hasRootCauseInstanceOf(ConnectException.class);
    }

    @Test
    void noRelaySchedulerRuns() {
        assertThat(context.getBeansOfType(NotificationRelayScheduler.class)).isEmpty();
    }
}
