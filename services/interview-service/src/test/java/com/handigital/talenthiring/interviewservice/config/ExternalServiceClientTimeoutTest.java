package com.handigital.talenthiring.interviewservice.config;

import com.handigital.talenthiring.interviewservice.client.AuthServiceClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Every downstream client has a bounded connect and read timeout: a hung
 * service fails the call instead of blocking the request thread forever, and
 * a downstream error surfaces as an error.
 */
class ExternalServiceClientTimeoutTest {

    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer server;

    @AfterEach
    void stop() {
        release.countDown();
        if (server != null) {
            server.stop(0);
        }
    }

    private String startServer(int status, boolean hang) throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            try {
                if (hang) {
                    release.await(30, TimeUnit.SECONDS);
                }
                exchange.sendResponseHeaders(status, -1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        return "http://localhost:" + server.getAddress().getPort();
    }

    @Test
    void hungDownstreamFailsWithinTheReadTimeout() throws Exception {
        RestClient client = ExternalServiceClientConfig.restClient(startServer(200, true),
                Duration.ofSeconds(2), Duration.ofMillis(300));

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.get().uri("/slow").retrieve().toBodilessEntity())
                .isInstanceOf(ResourceAccessException.class)
                .satisfies(ex -> org.assertj.core.api.Assertions.assertThat(ex.getCause())
                        .isInstanceOfAny(SocketTimeoutException.class, java.net.http.HttpTimeoutException.class));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void hungAuthServiceFailsWithinTheReadTimeout_andGivesNoIdentity() throws Exception {
        RestClient bean = new ExternalServiceClientConfig().authServiceRestClient(startServer(200, true),
                Duration.ofSeconds(2), Duration.ofMillis(300));
        AuthServiceClient client = new AuthServiceClient(bean);

        long start = System.nanoTime();
        assertThat(client.resolveAttendeeUserIds("Bearer caller").available()).isFalse();
        assertThat(client.resolveEmail(7, "Bearer caller")).isNull();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void downstreamServerErrorSurfacesAsAnError() throws Exception {
        RestClient client = ExternalServiceClientConfig.restClient(startServer(500, false),
                Duration.ofSeconds(2), Duration.ofSeconds(2));

        assertThatThrownBy(() -> client.get().uri("/boom").retrieve().toBodilessEntity())
                .isInstanceOf(HttpServerErrorException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application", "auth", "candidate", "job"})
    void everyClientHasBoundedTimeoutsConfigured(String downstream) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        Properties properties = yaml.getObject();

        for (String kind : new String[] {"connect-timeout", "read-timeout"}) {
            String raw = properties.getProperty(downstream + "-service." + kind);
            assertThat(raw).as(downstream + "-service." + kind).isNotBlank();
            String fallback = raw.startsWith("${") ? raw.substring(raw.indexOf(':') + 1, raw.length() - 1) : raw;
            Duration timeout = DurationStyle.detectAndParse(fallback);
            assertThat(timeout).as(downstream + "-service." + kind)
                    .isPositive().isLessThanOrEqualTo(Duration.ofSeconds(60));
        }
    }
}
