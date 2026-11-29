package com.handigital.talenthiring.apigateway.logging;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FrontendLogControllerTest extends GatewayIntegrationTest {

    @Test
    void acceptsValidPayloadWith202Accepted() {
        String json = """
                {
                  "timestamp": "2026-11-03T10:00:00.000+05:30",
                  "level": "ERROR",
                  "loggerName": "React.ErrorBoundary",
                  "message": "Sample frontend error",
                  "correlationId": "4a2b9f78-6512-4d1a-9f5b-1c3e7284b901",
                  "pageUrl": "/jobs"
                }
                """;

        HttpResponse<String> response = send("POST", "/api/v1/logs/frontend", Map.of("Content-Type", "application/json"), json);
        assertThat(response.statusCode()).isEqualTo(202);
    }

    @Test
    void rejectsOversizedPayloadWith413() {
        // Create > 32 KB payload
        String padding = "A".repeat(33 * 1024);
        String json = "{\"message\":\"" + padding + "\"}";

        HttpResponse<String> response = send("POST", "/api/v1/logs/frontend", Map.of("Content-Type", "application/json"), json);
        assertThat(response.statusCode()).isEqualTo(413);
    }

    @Test
    void rejectsMalformedJsonWith400() {
        String malformedJson = "{ not a valid json ";

        HttpResponse<String> response = send("POST", "/api/v1/logs/frontend", Map.of("Content-Type", "application/json"), malformedJson);
        assertThat(response.statusCode()).isEqualTo(400);
    }
}
