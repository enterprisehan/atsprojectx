package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With gateway.frontend.location set, the gateway serves the built frontend on
 * the same origin as the API: files, SPA routes, cache headers — while every
 * /api, /internal and /actuator path keeps its normal behaviour.
 */
class FrontendHostingIntegrationTest extends GatewayIntegrationTest {

    private static final String INDEX = "<!doctype html><title>Talent Hiring</title><div id=\"root\"></div>";
    private static final String ASSET = "console.log('app');";
    private static final Path SITE = createSite();

    @DynamicPropertySource
    static void frontend(DynamicPropertyRegistry registry) {
        registry.add("gateway.frontend.location", () -> SITE.toUri().toString());
    }

    private static Path createSite() {
        try {
            Path root = Files.createTempDirectory("gateway-frontend");
            Files.writeString(root.resolve("index.html"), INDEX, StandardCharsets.UTF_8);
            Files.createDirectories(root.resolve("assets"));
            Files.writeString(root.resolve("assets/index-3f9a1c.js"), ASSET, StandardCharsets.UTF_8);
            Files.writeString(root.resolve("favicon.svg"), "<svg/>", StandardCharsets.UTF_8);
            Files.writeString(root.getParent().resolve("gateway-frontend-outside.txt"), "outside", StandardCharsets.UTF_8);
            root.toFile().deleteOnExit();
            return root;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @ParameterizedTest(name = "GET {0} -> index.html")
    @CsvSource({"/", "/login", "/candidates/12", "/apply/logistics"})
    void servesIndexForTheRootAndClientRoutes(String path) {
        HttpResponse<String> response = send("GET", path);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(INDEX);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/html"));
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-cache");
        assertThat(response.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(response.headers().firstValue("X-Frame-Options")).hasValue("SAMEORIGIN");
        assertThat(upstreamsHit()).isEmpty();
    }

    @Test
    void servesHashedAssetsWithLongLivedCaching() {
        HttpResponse<String> response = send("GET", "/assets/index-3f9a1c.js");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(ASSET);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).contains("javascript"));
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(
                cache -> assertThat(cache).contains("max-age=31536000").contains("immutable"));
    }

    @Test
    void servesOtherFilesWithoutLongCaching() {
        HttpResponse<String> response = send("GET", "/favicon.svg");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-cache");
    }

    @ParameterizedTest(name = "GET {0} -> JSON 404")
    @CsvSource({"/assets/missing-abc.js", "/missing.png"})
    void missingFilesAreNotFound(String path) {
        HttpResponse<String> response = send("GET", path);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).doesNotContain(INDEX);
    }

    /**
     * Observed: Tomcat rejects these paths with 400 before they reach the
     * application; the resource lookup would also refuse them. Either way the
     * file outside the site root is never served.
     */
    @ParameterizedTest(name = "GET {0} -> rejected")
    @CsvSource({"/../gateway-frontend-outside.txt", "/%2e%2e/gateway-frontend-outside.txt",
            "/assets/../../gateway-frontend-outside.txt", "/assets/%2e%2e/%2e%2e/gateway-frontend-outside.txt"})
    void pathTraversalNeverServesFilesOutsideTheSite(String path) {
        HttpResponse<String> response = send("GET", path);

        assertThat(response.statusCode()).isIn(400, 404);
        assertThat(response.body()).doesNotContain("outside").doesNotContain(INDEX);
    }

    @Test
    void apiRoutesAreUnaffected() {
        assertThat(send("GET", "/api/v1/jobs").statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("job");

        HttpResponse<String> unmigrated = send("GET", "/api/v1/settings");
        assertThat(unmigrated.statusCode()).isEqualTo(404);
        assertThat(json(unmigrated).get("error").asString()).isEqualTo("ENDPOINT_NOT_MIGRATED");
    }

    @ParameterizedTest(name = "GET {0} -> JSON 404, never index.html")
    @CsvSource({"/api", "/api/v2/anything", "/internal/v1/notifications", "/actuator/health", "/actuator"})
    void reservedPrefixesNeverServeTheApp(String path) {
        HttpResponse<String> response = send("GET", path);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        assertThat(response.body()).doesNotContain(INDEX);
    }

    @Test
    void writesToTheAppAreNotAccepted() {
        HttpResponse<String> response = send("POST", "/candidates/12", Map.of(), "{}");

        assertThat(response.statusCode()).isIn(404, 405);
        assertThat(upstreamsHit()).isEmpty();
    }
}
