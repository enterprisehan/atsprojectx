package com.handigital.talenthiring.apigateway.error;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.servlet.function.EntityResponse;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Classification of upstream failures, without any network. */
@ExtendWith(OutputCaptureExtension.class)
class UpstreamFailureResponsesTest {

    /** Stands in for the upstream URL, host and port that real exception messages carry. */
    private static final String MARKER = "SECRET-UPSTREAM-DETAIL http://interview-svc.internal:8086/api/v1/x";

    static Stream<Arguments> failures() {
        return Stream.of(
                Arguments.of(new ConnectException(MARKER), 502, "UPSTREAM_UNAVAILABLE"),
                Arguments.of(new UnknownHostException(MARKER), 502, "UPSTREAM_UNAVAILABLE"),
                Arguments.of(new IOException(MARKER), 502, "UPSTREAM_UNAVAILABLE"),
                // E2: failing to connect is "unavailable", even though it extends HttpTimeoutException.
                Arguments.of(new HttpConnectTimeoutException(MARKER), 502, "UPSTREAM_UNAVAILABLE"),
                Arguments.of(new HttpTimeoutException(MARKER), 504, "UPSTREAM_TIMEOUT"));
    }

    @ParameterizedTest(name = "{0} -> {1} {2}")
    @MethodSource("failures")
    void classifiesTheCauseAndNeverEchoesItsMessage(IOException cause, int status, String error) {
        ServerResponse response = UpstreamFailureResponses.from("interview",
                new ResourceAccessException(MARKER, cause), request());

        assertThat(response.statusCode().value()).isEqualTo(status);
        GatewayErrorResponse body = entity(response);
        assertThat(body.status()).isEqualTo(status);
        assertThat(body.error()).isEqualTo(error);
        assertThat(body.path()).isEqualTo("/api/v1/interviews");
        assertThat(body.details()).isEmpty();
        assertThat(body.message()).doesNotContain("SECRET", "8086", "internal");
    }

    @Test
    void resourceAccessExceptionWithoutCauseIsUnavailable() {
        ServerResponse response = UpstreamFailureResponses.from("interview",
                new ResourceAccessException(MARKER), request());

        assertThat(response.statusCode().value()).isEqualTo(502);
        assertThat(entity(response).error()).isEqualTo("UPSTREAM_UNAVAILABLE");
    }

    /** E4: one WARN line with the route ID and exception class name only. */
    @Test
    void logsRouteAndCauseClassOnly(CapturedOutput output) {
        UpstreamFailureResponses.from("interview",
                new ResourceAccessException(MARKER, new ConnectException(MARKER)), request());

        assertThat(output.getAll())
                .contains("WARN")
                .contains("Upstream request failed: route=interview cause=java.net.ConnectException")
                .doesNotContain("SECRET", "8086", "interview-svc", "/api/v1/");
    }

    private static ServerRequest request() {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest("GET", "/api/v1/interviews");
        servletRequest.setQueryString("page=1&size=20");
        return ServerRequest.create(servletRequest, List.of());
    }

    @SuppressWarnings("unchecked")
    private static GatewayErrorResponse entity(ServerResponse response) {
        return ((EntityResponse<GatewayErrorResponse>) response).entity();
    }
}
