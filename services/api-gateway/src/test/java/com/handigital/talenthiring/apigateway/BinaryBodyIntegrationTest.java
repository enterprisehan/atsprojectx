package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream.RecordedRequest;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Résumé downloads and document uploads must cross the gateway byte for byte. */
class BinaryBodyIntegrationTest extends GatewayIntegrationTest {

    /** Every byte value, repeated: catches any text decoding or line-ending rewrite. */
    private static byte[] allByteValues(int repeats) {
        byte[] bytes = new byte[256 * repeats];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        return bytes;
    }

    @Test
    void returnsBinaryDownloadBytesIntact() {
        byte[] pdf = allByteValues(64); // 16 KiB
        CANDIDATE.respondWith(200, Map.of(
                "Content-Type", "application/pdf",
                "Content-Disposition", "attachment; filename=\"resume.pdf\""), pdf);

        HttpResponse<byte[]> response = sendBytes("GET", "/api/v1/candidates/12/resume", Map.of(), null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/pdf");
        assertThat(response.headers().firstValue("Content-Disposition"))
                .hasValue("attachment; filename=\"resume.pdf\"");
        assertThat(response.body()).isEqualTo(pdf);
    }

    @Test
    void forwardsMultipartUploadBodyIntact() {
        String boundary = "----gateway-test-boundary-7MA4YWxkTrZu0gW";
        byte[] file = allByteValues(32); // 8 KiB of binary content
        byte[] body = multipart(boundary, file);
        String contentType = "multipart/form-data; boundary=" + boundary;

        HttpResponse<byte[]> response = sendBytes("POST", "/api/v1/documents/upload",
                Map.of("Content-Type", contentType), body);

        assertThat(response.statusCode()).isEqualTo(200);
        RecordedRequest received = DOCUMENT.onlyRequest();
        assertThat(received.rawBody()).isEqualTo(body);
        // Observed, not chosen: the forwarded Content-Type is re-serialized by the
        // servlet layer (space after ';' dropped, request charset appended). The
        // boundary, which the service needs to parse the body, is unchanged.
        assertThat(received.header("Content-Type"))
                .isEqualTo("multipart/form-data;boundary=" + boundary + ";charset=UTF-8");
    }

    /** Documents that the same charset rewrite applies to JSON request bodies. */
    @Test
    void forwardsJsonRequestContentTypeWithCharsetAppended() {
        send("POST", "/api/v1/jobs", Map.of(), "{\"title\":\"Engineer\"}");

        RecordedRequest received = JOB.onlyRequest();
        assertThat(received.body()).isEqualTo("{\"title\":\"Engineer\"}");
        assertThat(received.header("Content-Type")).isEqualTo("application/json;charset=UTF-8");
    }

    private static byte[] multipart(String boundary, byte[] file) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"ownerType\"\r\n\r\n"
                + "CANDIDATE\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"resume.pdf\"\r\n"
                + "Content-Type: application/pdf\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.writeBytes(file);
        out.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }
}
