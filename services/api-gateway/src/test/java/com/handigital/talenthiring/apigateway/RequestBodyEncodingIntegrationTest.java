package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream.RecordedRequest;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Request bodies whose encoding interacts with how the gateway rebuilds the
 * query string from the servlet's request parameters.
 */
class RequestBodyEncodingIntegrationTest extends GatewayIntegrationTest {

        /**
         * A form-encoded body must stay in the body. The servlet parameter map of a
         * form POST also contains the body fields; none of them may leak into the
         * forwarded query string (a password there would end up in access logs).
         */
        @Test
        void formEncodedBodyFieldsStayInTheBodyAndOutOfTheQuery() {
                String form = "username=gw-user&password=form-secret-value";

                HttpResponse<byte[]> response = sendBytes("POST", "/api/v1/auth/login?source=form",
                                Map.of("Content-Type", "application/x-www-form-urlencoded"),
                                form.getBytes(StandardCharsets.UTF_8));

                assertThat(response.statusCode()).isEqualTo(200);
                RecordedRequest received = AUTH.onlyRequest();
                assertThat(received.rawPathAndQuery()).isEqualTo("/api/v1/auth/login?source=form");
                assertThat(received.rawPathAndQuery()).doesNotContain("password", "form-secret-value", "username");
                assertThat(received.body()).contains("password=form-secret-value").contains("username=gw-user");
        }

        /** A multipart upload keeps its query string as well as its body. */
        @Test
        void multipartUploadKeepsItsQueryString() {
                String boundary = "----gateway-test-boundary-query";
                byte[] body = ("--" + boundary + "\r\n"
                                + "Content-Disposition: form-data; name=\"file\"; filename=\"a.txt\"\r\n"
                                + "Content-Type: text/plain\r\n\r\n"
                                + "hello\r\n"
                                + "--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);

                HttpResponse<byte[]> response = sendBytes("POST",
                                "/api/v1/documents/upload?documentType=RESUME&ownerId=12",
                                Map.of("Content-Type", "multipart/form-data; boundary=" + boundary), body);

                assertThat(response.statusCode()).isEqualTo(200);
                RecordedRequest received = DOCUMENT.onlyRequest();
                assertThat(received.rawBody()).isEqualTo(body);
                assertThat(received.rawPathAndQuery())
                                .isEqualTo("/api/v1/documents/upload?documentType=RESUME&ownerId=12");
        }

        /**
         * The frontend uploads résumés and JDs as base64 inside JSON. Candidate
         * Service accepts up to a 20 MB request, so the gateway must forward a body
         * of that size intact.
         */
        @Test
        void largeJsonBodyIsForwardedIntact() {
                byte[] base64Like = new byte[20 * 1024 * 1024];
                Arrays.fill(base64Like, (byte) 'A');
                byte[] json = ("{\"resume\":\"" + new String(base64Like, StandardCharsets.US_ASCII) + "\"}")
                                .getBytes(StandardCharsets.US_ASCII);

                HttpResponse<byte[]> response = sendBytes("POST", "/api/v1/candidates",
                                Map.of("Content-Type", "application/json"), json);

                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(CANDIDATE.onlyRequest().rawBody()).isEqualTo(json);
        }
}
