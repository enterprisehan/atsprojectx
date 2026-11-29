package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Response headers the frontend reads must survive the gateway: the CSV export
 * reports its row count and missing IDs in X-Total-Rows / X-Missing-Ids, and
 * downloads name their file through Content-Disposition.
 */
class ResponseHeaderForwardingIntegrationTest extends GatewayIntegrationTest {

    @Test
    void forwardsExportResponseHeadersUnchanged() {
        String csv = "id,name\n1,Asha\n2,Ravi\n3,Meena\n";
        CANDIDATE.respondWith(200, Map.of(
                "Content-Type", "text/csv;charset=UTF-8",
                "Content-Disposition", "attachment; filename=\"candidates.csv\"",
                "X-Total-Rows", "3",
                "X-Missing-Ids", "7,9"), csv.getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> response = send("GET", "/api/v1/candidates/export?ids=1,2,3,7,9");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("text/csv;charset=UTF-8");
        assertThat(response.headers().firstValue("Content-Disposition"))
                .hasValue("attachment; filename=\"candidates.csv\"");
        assertThat(response.headers().firstValue("X-Total-Rows")).hasValue("3");
        assertThat(response.headers().firstValue("X-Missing-Ids")).hasValue("7,9");
        assertThat(response.body()).isEqualTo(csv);
    }

    @Test
    void forwardsUpstreamContentTypeForJsonResponses() {
        JOB.respondWith(200, Map.of("Content-Type", "application/json;charset=UTF-8"),
                "{\"status\":\"success\"}".getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> response = send("GET", "/api/v1/jobs");

        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/json;charset=UTF-8");
    }
}
