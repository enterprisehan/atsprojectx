package com.handigital.talenthiring.applicationservice.client;

import com.handigital.talenthiring.applicationservice.client.ResumeUploadAttemptResult.Kind;
import com.handigital.talenthiring.applicationservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.security.ServiceTokenIssuer;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The relay's client for document-service's internal resume boundary,
 * against a loopback stub: the token is bound to the application ENTITY
 * (tenant, eventId = application id), the body is only the file, no user token
 * leaks in, and every response class maps to the right retry decision.
 * Keys are generated per run.
 */
class ApplicationResumeUploadClientTest {

    private static final KeyPair KEYS = rsa();

    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private HttpServer server;

    @AfterEach
    void stop() {
        RequestContextHolder.resetRequestAttributes();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void tokenIsBoundToTheApplicationEntity_andOnlyTheFileIsSent() throws Exception {
        UUID documentId = UUID.randomUUID();
        Application application = application("tenant-entity");
        ApplicationResumeUploadClient client = client(201, "{\"documentId\":\"" + documentId + "\"}", 0);
        MockHttpServletRequest userRequest = new MockHttpServletRequest();
        userRequest.addHeader("Authorization", "Bearer user-access-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(userRequest));

        ResumeUploadAttemptResult result = client.upload(application, "cv.pdf", "%PDF-1.4".getBytes());

        assertThat(result.kind()).isEqualTo(Kind.DELIVERED);
        assertThat(result.documentId()).isEqualTo(documentId);
        assertThat(path.get()).isEqualTo("/internal/v1/applications/" + application.getId() + "/resume");
        assertThat(authorization.get()).startsWith("Bearer ").doesNotContain("user-access-token");
        Claims claims = Jwts.parser().verifyWith(KEYS.getPublic()).build()
                .parseSignedClaims(authorization.get().substring(7)).getPayload();
        assertThat(claims.get("tenantId", String.class)).isEqualTo("tenant-entity");
        assertThat(claims.get("eventId", String.class)).isEqualTo(application.getId().toString());
        assertThat(claims.getAudience()).containsExactly("document-service");
        assertThat(claims.get("scope", String.class)).isEqualTo("document.application-resume:write");
        assertThat(Duration.between(claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant()))
                .isLessThanOrEqualTo(Duration.ofSeconds(60));
        JsonNode sent = new JsonMapper().readTree(body.get());
        assertThat(sent.propertyNames()).containsExactlyInAnyOrder("originalFilename", "data");
        assertThat(Base64.getDecoder().decode(sent.get("data").asString())).isEqualTo("%PDF-1.4".getBytes());
    }

    @Test
    void replay200_isDeliveredWithTheSameId() throws Exception {
        UUID documentId = UUID.randomUUID();
        ResumeUploadAttemptResult result = client(200, "{\"documentId\":\"" + documentId + "\",\"replayed\":true}", 0)
                .upload(application("t"), "cv.pdf", new byte[]{1});

        assertThat(result.kind()).isEqualTo(Kind.DELIVERED);
        assertThat(result.documentId()).isEqualTo(documentId);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "409 | {\"code\":\"UPLOAD_IN_PROGRESS\"}      | RETRY     | UPLOAD_IN_PROGRESS",
            "503 | {\"code\":\"SCAN_UNAVAILABLE\"}        | RETRY     | SCAN_UNAVAILABLE",
            "500 | {}                                     | RETRY     | HTTP_500",
            "502 | not json                               | RETRY     | HTTP_502",
            "401 | {\"error\":\"AUTH_ERROR\"}             | RETRY     | HTTP_401",
            "403 | {\"error\":\"PERMISSION_DENIED\"}      | RETRY     | HTTP_403",
            "409 | {\"code\":\"DOCUMENT_ALREADY_EXISTS\"} | PERMANENT | DOCUMENT_ALREADY_EXISTS",
            "413 | {}                                     | PERMANENT | TOO_LARGE",
            "415 | {}                                     | PERMANENT | UNSUPPORTED_CONTENT",
            "422 | {\"code\":\"MALWARE_DETECTED\"}        | PERMANENT | MALWARE_DETECTED",
            "400 | {\"code\":\"lower case is not a code\"} | PERMANENT | HTTP_400",
            "201 | {}                                     | RETRY     | HTTP_201_WITHOUT_DOCUMENT_ID",
            "201 | {\"documentId\":\"not-a-uuid\"}         | RETRY     | HTTP_201_WITHOUT_DOCUMENT_ID"
    })
    void responsesAreClassifiedForTheRelay(int status, String responseBody, Kind kind, String code) throws Exception {
        ResumeUploadAttemptResult result = client(status, responseBody, 0).upload(application("t"), "cv.pdf", new byte[]{1});

        assertThat(result.kind()).isEqualTo(kind);
        assertThat(result.errorCode()).isEqualTo(code);
        assertThat(result.documentId()).isNull();
    }

    @Test
    void timeoutAndRefusedConnection_areRetryable() throws Exception {
        ResumeUploadAttemptResult slow = client(201, "{}", 2500).upload(application("t"), "cv.pdf", new byte[]{1});
        assertThat(slow.kind()).isEqualTo(Kind.RETRY);
        assertThat(slow.errorCode()).startsWith("UNAVAILABLE_");

        RestClient refused = RestClient.builder().baseUrl("http://127.0.0.1:9").build();
        ResumeUploadAttemptResult down = new ApplicationResumeUploadClient(refused, issuer())
                .upload(application("t"), "cv.pdf", new byte[]{1});
        assertThat(down.kind()).isEqualTo(Kind.RETRY);
    }

    @Test
    void issuerRefusesAnApplicationWithoutIdOrTenant() {
        Application noId = mock(Application.class);
        when(noId.getTenantId()).thenReturn("t");
        Application noTenant = mock(Application.class);
        when(noTenant.getId()).thenReturn(UUID.randomUUID());
        when(noTenant.getTenantId()).thenReturn(" ");

        assertThatThrownBy(() -> issuer().issueDocumentApplicationResumeToken(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer().issueDocumentApplicationResumeToken(noId))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer().issueDocumentApplicationResumeToken(noTenant))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private ApplicationResumeUploadClient client(int status, String responseBody, long delayMillis) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofSeconds(1));
        RestClient restClient = RestClient.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .requestFactory(factory)
                .build();
        return new ApplicationResumeUploadClient(restClient, issuer());
    }

    private static Application application(String tenant) {
        Application application = mock(Application.class);
        UUID id = UUID.randomUUID();
        when(application.getId()).thenReturn(id);
        when(application.getTenantId()).thenReturn(tenant);
        return application;
    }

    private static ServiceTokenIssuer issuer() {
        return new ServiceTokenIssuer(new ServiceTokenSigningKey(KEYS.getPrivate()),
                "application-service-v1", Duration.ofSeconds(60));
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
