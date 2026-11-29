package com.handigital.talenthiring.documentservice.security;

import com.handigital.talenthiring.documentservice.model.DocumentMetadata;
import com.handigital.talenthiring.documentservice.model.DocumentType;
import com.handigital.talenthiring.documentservice.repository.DocumentMetadataRepository;
import com.handigital.talenthiring.documentservice.testsupport.FakeClamd;
import com.handigital.talenthiring.documentservice.testsupport.ResumeSamples;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import com.handigital.talenthiring.documentservice.testsupport.ServiceTokens;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.PublicKey;
import java.sql.Connection;
import java.sql.PreparedStatement;
import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * POST /internal/v1/applications/{applicationId}/resume through the REAL
 * embedded Tomcat (RANDOM_PORT): the full servlet filter chain, not MockMvc's
 * security-chain-only setup — the servlet-level JwtAuthenticationFilter
 * registration would otherwise hide here (see SecurityConfig).
 *
 * Proves: only an Application Service token with aud document-service and the
 * application-resume scope stores a file; tenant and owner come only from the
 * token; owner/document type are fixed; only PDF/DOC/DOCX bytes are stored;
 * the 10 MB limit holds; one resume per application even under concurrent
 * requests; nothing else on /internal is reachable; the service token never
 * works on /api; tokens and file content never reach the logs; and the
 * existing staff JWT API still works through real Tomcat.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(InternalApplicationResumeIntegrationTest.StaffJwtKey.class)
@ExtendWith(OutputCaptureExtension.class)
class InternalApplicationResumeIntegrationTest {

    private static final String TENANT_A = "internal-resume-tenant-a";
    private static final String TENANT_B = "internal-resume-tenant-b";
    private static final String PATH = "/internal/v1/applications/%s/resume";
    private static final KeyPair APPLICATION_KEYS = ServiceTokens.rsa();
    private static final KeyPair FOREIGN_KEYS = ServiceTokens.rsa();
    private static final FakeClamd CLAMD = new FakeClamd();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("application-service.service-token.public-key",
                () -> ServiceTokens.pem(APPLICATION_KEYS.getPublic()));
        registry.add("document.internal-resume-upload.enabled", () -> "true");
        registry.add("document.malware-scan.clamav.host", () -> "127.0.0.1");
        registry.add("document.malware-scan.clamav.port", CLAMD::port);
        registry.add("document.malware-scan.clamav.read-timeout", () -> "2s");
        registry.add("document.malware-scan.clamav.total-timeout", () -> "3s");
        // Disable background outbox relay so its scheduled DB polls do not race with
        // noDatabaseConnectionIsHeldWhileTheScanRuns() asserting zero active pool connections.
        registry.add("audit.outbox.relay.enabled", () -> "false");
    }

    @AfterAll
    static void stopClamd() {
        CLAMD.close();
    }

    @BeforeEach
    void resetClamd() {
        CLAMD.reset();
    }

    @LocalServerPort private int port;
    @Autowired private DocumentMetadataRepository repository;
    @Autowired private ApplicationContext context;
    @Autowired private DataSource dataSource;
    @Value("${document.storage.local.root-dir}") private String storageRoot;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final JsonMapper json = new JsonMapper();

    // ================================================================ success

    @Test
    void validToken_storesTheResumeUnderTheTokensTenantAndApplication_andReturnsOnlyTheId() throws Exception {
        UUID applicationId = UUID.randomUUID();

        HttpResponse<String> response = upload(token(TENANT_A, applicationId), applicationId,
                body("Jane Doe CV.pdf", ResumeSamples.pdf("ok")));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        JsonNode node = json.readTree(response.body());
        assertThat(node.propertyNames()).containsExactly("documentId");

        List<DocumentMetadata> rows = resumes(TENANT_A, applicationId);
        assertThat(rows).hasSize(1);
        DocumentMetadata row = rows.get(0);
        assertThat(row.getId().toString()).isEqualTo(node.get("documentId").asString());
        assertThat(row.getOwnerType()).isEqualTo("APPLICATION");
        assertThat(row.getDocumentType()).isEqualTo(DocumentType.RESUME);
        assertThat(row.getContentType()).isEqualTo("application/pdf");
        assertThat(row.getOriginalFilename()).isEqualTo("Jane Doe CV.pdf");
        assertThat(row.getUploadedBy()).isEqualTo("service:application-service");
        assertThat(row.getStorageKey()).startsWith("tenants/" + TENANT_A + "/applications/" + applicationId + "/documents/");
        assertThat(Files.readAllBytes(Path.of(storageRoot).resolve(row.getStorageKey()))).isEqualTo(ResumeSamples.pdf("ok"));
    }

    @Test
    void docxIsAccepted_andLabelledFromItsBytes_whileLegacyDocIsRefused() throws Exception {
        UUID docApp = UUID.randomUUID();
        UUID docxApp = UUID.randomUUID();

        assertRefused(upload(token(TENANT_A, docApp), docApp, body("cv", ResumeSamples.doc())), 415, docApp);
        assertThat(upload(token(TENANT_A, docxApp), docxApp, body("cv", ResumeSamples.docx())).statusCode()).isEqualTo(201);

        assertThat(resumes(TENANT_A, docxApp).get(0).getContentType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(resumes(TENANT_A, docxApp).get(0).getOriginalFilename()).isEqualTo("cv.docx");
    }

    // ========================================================= authentication

    @Test
    void missingToken_is401() throws Exception {
        UUID applicationId = UUID.randomUUID();
        assertRefused(post(applicationId, body("cv.pdf", ResumeSamples.pdf("x")), Map.of()), 401, applicationId);
    }

    @Test
    void malformedOrForeignOrExpiredTokens_are401() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String body = body("cv.pdf", ResumeSamples.pdf("x"));

        for (String bad : List.of(
                "not-a-jwt",
                ServiceTokens.builder(FOREIGN_KEYS.getPrivate(), TENANT_A, applicationId).build(),
                ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), TENANT_A, applicationId)
                        .issuedAt(Instant.now().minusSeconds(300)).lifetime(Duration.ofSeconds(30)).build(),
                ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), TENANT_A, applicationId).issuer("offer-service").build(),
                ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), TENANT_A, applicationId).subject("job-service").build(),
                ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), TENANT_A, applicationId).audience("job-service").build(),
                ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), TENANT_A, applicationId).type("access").build(),
                ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), null, applicationId).build(),
                ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), TENANT_A, null).build())) {
            assertRefused(upload(bad, applicationId, body), 401, applicationId);
        }
    }

    @Test
    void wrongOrMissingScope_is403_includingTheAccountContactScope() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String body = body("cv.pdf", ResumeSamples.pdf("x"));

        for (String scope : new String[]{"candidate.account-contact:read", "job.candidate-view:read",
                "notification.notifications:write", "document.application-resume:read", null}) {
            String token = ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), TENANT_A, applicationId).scope(scope).build();
            assertRefused(upload(token, applicationId, body), 403, applicationId);
        }
    }

    @Test
    void staffAccessJwt_neverAuthenticatesOnTheInternalBoundary() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String body = body("cv.pdf", ResumeSamples.pdf("x"));
        String staff = staffJwt(TENANT_A, List.of("candidate.edit", "job.manage", "offer.manage", "user.manage"));

        assertRefused(upload(staff, applicationId, body), 401, applicationId);
        assertRefused(post(applicationId, body, Map.of("Cookie", "auth_access=" + staff)), 401, applicationId);
    }

    @Test
    void serviceTokenInACookie_isIgnored() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String token = token(TENANT_A, applicationId);

        assertRefused(post(applicationId, body("cv.pdf", ResumeSamples.pdf("x")),
                Map.of("Cookie", "auth_access=" + token)), 401, applicationId);
    }

    @Test
    void serviceToken_cannotActAsAUserOnTheJwtApi() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String token = token(TENANT_A, applicationId);
        String jwtApiBody = """
                {"ownerType":"APPLICATION","ownerId":"%s","documentType":"RESUME",
                 "originalFilename":"cv.pdf","contentType":"application/pdf","data":"%s"}
                """.formatted(applicationId, ResumeSamples.base64(ResumeSamples.pdf("x")));

        HttpResponse<String> upload = send(HttpRequest.newBuilder(uri("/api/v1/documents"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jwtApiBody)).build());
        HttpResponse<String> list = send(HttpRequest.newBuilder(uri("/api/v1/documents/owners/APPLICATION/" + applicationId))
                .header("Authorization", "Bearer " + token).GET().build());

        assertThat(upload.statusCode()).isEqualTo(401);
        assertThat(list.statusCode()).isEqualTo(401);
        assertThat(resumes(TENANT_A, applicationId)).isEmpty();
    }

    // =========================================================== owner binding

    @Test
    void pathApplicationOtherThanTheTokensEventId_is403() throws Exception {
        UUID bound = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        HttpResponse<String> response = upload(token(TENANT_A, bound), other, body("cv.pdf", ResumeSamples.pdf("x")));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(resumes(TENANT_A, other)).isEmpty();
        assertThat(resumes(TENANT_A, bound)).isEmpty();
    }

    @Test
    void nonCanonicalPathForm_ofTheBoundApplication_is403() throws Exception {
        UUID bound = UUID.randomUUID();
        HttpResponse<String> response = send(HttpRequest.newBuilder(
                        uri(PATH.formatted(bound.toString().toUpperCase())))
                .header("Authorization", "Bearer " + token(TENANT_A, bound))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body("cv.pdf", ResumeSamples.pdf("x")))).build());

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(resumes(TENANT_A, bound)).isEmpty();
    }

    @Test
    void ownerTenantTypeOrUploaderInTheBody_isRejected_notHonoured() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String data = ResumeSamples.base64(ResumeSamples.pdf("x"));

        for (String extra : List.of(
                "\"tenantId\":\"" + TENANT_B + "\"",
                "\"ownerType\":\"OFFER\"",
                "\"ownerId\":\"" + UUID.randomUUID() + "\"",
                "\"documentType\":\"OFFER_LETTER\"",
                "\"contentType\":\"text/html\"",
                "\"uploadedBy\":\"admin\"")) {
            String body = "{\"originalFilename\":\"cv.pdf\",\"data\":\"" + data + "\"," + extra + "}";
            assertRefused(upload(token(TENANT_A, applicationId), applicationId, body), 400, applicationId);
        }
        assertThat(repository.findAllByTenantIdAndOwnerTypeAndOwnerId(TENANT_B, "APPLICATION", applicationId.toString()))
                .isEmpty();
    }

    @Test
    void tenantsAreIndependent_andNeitherSeesTheOthersResume() throws Exception {
        UUID applicationId = UUID.randomUUID();

        assertThat(upload(token(TENANT_A, applicationId), applicationId, body("a.pdf", ResumeSamples.pdf("a")))
                .statusCode()).isEqualTo(201);
        // Same application id in another tenant: a different owner, so not a duplicate.
        assertThat(upload(token(TENANT_B, applicationId), applicationId, body("b.pdf", ResumeSamples.pdf("b")))
                .statusCode()).isEqualTo(201);

        UUID tenantADocument = resumes(TENANT_A, applicationId).get(0).getId();
        HttpResponse<String> crossTenantRead = send(HttpRequest.newBuilder(uri("/api/v1/documents/" + tenantADocument))
                .header("Authorization", "Bearer " + staffJwt(TENANT_B, List.of("candidate.view"))).GET().build());
        HttpResponse<String> sameTenantRead = send(HttpRequest.newBuilder(uri("/api/v1/documents/" + tenantADocument))
                .header("Authorization", "Bearer " + staffJwt(TENANT_A, List.of("candidate.view"))).GET().build());

        assertThat(crossTenantRead.statusCode()).isEqualTo(404);
        assertThat(sameTenantRead.statusCode()).isEqualTo(200);
        assertThat(resumes(TENANT_B, applicationId).get(0).getStorageKey()).startsWith("tenants/" + TENANT_B + "/");
    }

    // ======================================================== file validation

    @Test
    void disallowedOrMalformedFiles_are415_andNothingIsStored() throws Exception {
        record Case(String filename, byte[] data) {
        }
        for (Case c : List.of(
                new Case("cv.txt", ResumeSamples.text()),
                new Case("cv.pdf", ResumeSamples.text()),
                new Case("photo.png", ResumeSamples.png()),
                new Case("cv.pdf", ResumeSamples.windowsExecutable()),
                new Case("cv.pdf", ResumeSamples.truncatedPdf()),
                new Case("cv.doc", ResumeSamples.doc()),
                new Case("cv.docx", ResumeSamples.otherZip()),
                new Case("cv.docx", ResumeSamples.docm()),
                new Case("cv.docx", ResumeSamples.docxWithCaseVariantVbaPart()),
                new Case("cv.docx", ResumeSamples.docxWithExternalTemplate()),
                new Case("cv.docx", ResumeSamples.docxWithMismatchedLocalHeader()),
                new Case("cv.docx", ResumeSamples.docxWithDtd()),
                new Case("cv.pdf", ResumeSamples.pdfWithName("/J#61vaScript")),
                new Case("cv.docx", ResumeSamples.pdf("mismatch")),
                new Case("cv.html", ResumeSamples.pdf("mismatch")))) {
            UUID applicationId = UUID.randomUUID();
            assertRefused(upload(token(TENANT_A, applicationId), applicationId, body(c.filename(), c.data())), 415, applicationId);
        }
    }

    @Test
    void invalidBase64_emptyData_orMissingFilename_are400() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String token = token(TENANT_A, applicationId);
        String pdf = ResumeSamples.base64(ResumeSamples.pdf("x"));

        for (String body : List.of(
                "{\"originalFilename\":\"cv.pdf\",\"data\":\"%%%not-base64\"}",
                "{\"originalFilename\":\"cv.pdf\",\"data\":\"\"}",
                "{\"originalFilename\":\"cv.pdf\"}",
                "{\"data\":\"" + pdf + "\"}",
                "{\"originalFilename\":\"" + "a".repeat(256) + ".pdf\",\"data\":\"" + pdf + "\"}")) {
            assertRefused(upload(token, applicationId, body), 400, applicationId);
        }
    }

    @Test
    void oversizedResume_is413_andNothingIsStored() throws Exception {
        UUID applicationId = UUID.randomUUID();
        // One Base64 quantum over the encoded length of exactly 10 MB.
        String oversized = "A".repeat(13_981_016 + 4);

        assertRefused(upload(token(TENANT_A, applicationId), applicationId,
                "{\"originalFilename\":\"cv.pdf\",\"data\":\"" + oversized + "\"}"), 413, applicationId);
    }

    // =========================================================== one resume

    @Test
    void secondResumeForTheSameApplication_is409_andTheFirstIsKept() throws Exception {
        UUID applicationId = UUID.randomUUID();

        assertThat(upload(token(TENANT_A, applicationId), applicationId, body("first.pdf", ResumeSamples.pdf("1")))
                .statusCode()).isEqualTo(201);
        assertThat(upload(token(TENANT_A, applicationId), applicationId, body("second.pdf", ResumeSamples.pdf("2")))
                .statusCode()).isEqualTo(409);

        List<DocumentMetadata> rows = resumes(TENANT_A, applicationId);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getOriginalFilename()).isEqualTo("first.pdf");
        assertThat(storedFiles(TENANT_A, applicationId)).hasSize(1);
    }

    @Test
    void concurrentUploadsForTheSameApplication_storeExactlyOne_andTheRestAre409() throws Exception {
        UUID applicationId = UUID.randomUUID();
        int attempts = 10;
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                String token = token(TENANT_A, applicationId);
                String body = body("cv-" + i + ".pdf", ResumeSamples.pdf("race-" + i));
                results.add(pool.submit(() -> {
                    start.await();
                    return upload(token, applicationId, body).statusCode();
                }));
            }
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(60, TimeUnit.SECONDS));
            }
            // Losers get 409 UPLOAD_IN_PROGRESS (lock busy) or DOCUMENT_ALREADY_EXISTS (winner committed).
            assertThat(Collections.frequency(statuses, 201)).as("statuses %s", statuses).isEqualTo(1);
            assertThat(Collections.frequency(statuses, 409)).as("statuses %s", statuses).isEqualTo(attempts - 1);
        } finally {
            pool.shutdownNow();
        }

        assertThat(resumes(TENANT_A, applicationId)).hasSize(1);
        assertThat(storedFiles(TENANT_A, applicationId)).hasSize(1);
    }

    // ======================================================= F6b: malware scan

    @Test
    void everyStoredResumeWasScanned_withTheExactBytes() throws Exception {
        UUID applicationId = UUID.randomUUID();

        assertThat(upload(token(TENANT_A, applicationId), applicationId, body("cv.pdf", ResumeSamples.pdf("scanned")))
                .statusCode()).isEqualTo(201);

        assertThat(CLAMD.scans()).isEqualTo(1);
        assertThat(CLAMD.lastReceived()).isEqualTo(ResumeSamples.pdf("scanned"));
    }

    @Test
    void infected_is422MalwareDetected_andNothingIsStored_norTheSignatureRevealed() throws Exception {
        CLAMD.mode(FakeClamd.Mode.INFECTED);
        UUID applicationId = UUID.randomUUID();

        HttpResponse<String> response = upload(token(TENANT_A, applicationId), applicationId,
                body("cv.pdf", ResumeSamples.pdf("bad")));

        assertRefused(response, 422, applicationId);
        assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo("MALWARE_DETECTED");
        assertThat(response.body()).doesNotContain("Test.Fake-Signature");
    }

    @Test
    void scannerUnavailable_failsClosedWith503_andNothingIsStored() throws Exception {
        for (FakeClamd.Mode mode : List.of(FakeClamd.Mode.ERROR, FakeClamd.Mode.MALFORMED, FakeClamd.Mode.DROP,
                FakeClamd.Mode.HANG)) {
            CLAMD.mode(mode);
            UUID applicationId = UUID.randomUUID();

            HttpResponse<String> response = upload(token(TENANT_A, applicationId), applicationId,
                    body("cv.pdf", ResumeSamples.pdf("unavailable")));

            assertRefused(response, 503, applicationId);
            assertThat(json.readTree(response.body()).get("code").asString()).as(mode.name()).isEqualTo("SCAN_UNAVAILABLE");
            assertThat(response.headers().firstValue("Retry-After")).contains("30");
        }
    }

    @Test
    void structurallyInvalidFilesAreNeverSentToTheScanner() throws Exception {
        UUID applicationId = UUID.randomUUID();

        upload(token(TENANT_A, applicationId), applicationId, body("cv.docx", ResumeSamples.docm()));

        assertThat(CLAMD.scans()).isZero();
    }

    @Test
    void noDatabaseConnectionIsHeldWhileTheScanRuns() throws Exception {
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        UUID applicationId = UUID.randomUUID();
        CLAMD.mode(FakeClamd.Mode.BLOCK_THEN_CLEAN);
        CLAMD.armBlock();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<HttpResponse<String>> pending = executor.submit(() ->
                    upload(token(TENANT_A, applicationId), applicationId, body("cv.pdf", ResumeSamples.pdf("slow-scan"))));
            assertThat(CLAMD.awaitBlocked(10)).as("the scan started").isTrue();

            // The request is inside the scan right now: it must not be holding a pooled connection.
            assertThat(pool.getActiveConnections()).isZero();

            CLAMD.release();
            assertThat(pending.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
        } finally {
            CLAMD.release();
            executor.shutdownNow();
        }
    }

    // ================================================= F3: idempotent retries

    @Test
    void sameContentSentAgain_returns200WithTheSameId_andWritesNothing() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String body = body("cv.pdf", ResumeSamples.pdf("retry"));

        HttpResponse<String> first = upload(token(TENANT_A, applicationId), applicationId, body);
        assertThat(first.statusCode()).isEqualTo(201);
        String documentId = json.readTree(first.body()).get("documentId").asString();

        for (int i = 0; i < 2; i++) {
            HttpResponse<String> replay = upload(token(TENANT_A, applicationId), applicationId,
                    body(i == 0 ? "cv.pdf" : "renamed.pdf", ResumeSamples.pdf("retry")));
            assertThat(replay.statusCode()).isEqualTo(200);
            JsonNode node = json.readTree(replay.body());
            assertThat(node.get("documentId").asString()).isEqualTo(documentId);
            assertThat(node.get("replayed").asBoolean()).isTrue();
        }
        assertThat(resumes(TENANT_A, applicationId)).hasSize(1);
        assertThat(storedFiles(TENANT_A, applicationId)).hasSize(1);
    }

    @Test
    void differentContent_is409AlreadyExists_andNeverRevealsTheExistingId() throws Exception {
        UUID applicationId = UUID.randomUUID();
        HttpResponse<String> first = upload(token(TENANT_A, applicationId), applicationId,
                body("cv.pdf", ResumeSamples.pdf("original")));
        String documentId = json.readTree(first.body()).get("documentId").asString();

        HttpResponse<String> other = upload(token(TENANT_A, applicationId), applicationId,
                body("cv.pdf", ResumeSamples.pdf("different")));

        assertThat(other.statusCode()).isEqualTo(409);
        assertThat(json.readTree(other.body()).get("code").asString()).isEqualTo("DOCUMENT_ALREADY_EXISTS");
        assertThat(other.body()).doesNotContain(documentId).doesNotContain("documentId");
        assertThat(resumes(TENANT_A, applicationId)).hasSize(1);
        assertThat(storedFiles(TENANT_A, applicationId)).hasSize(1);
    }

    @Test
    void sameContent_inAnotherTenantOrApplication_isNeverAReplay() throws Exception {
        UUID applicationId = UUID.randomUUID();
        UUID otherApplication = UUID.randomUUID();
        String body = body("cv.pdf", ResumeSamples.pdf("shared-bytes"));

        String original = json.readTree(upload(token(TENANT_A, applicationId), applicationId, body).body())
                .get("documentId").asString();
        HttpResponse<String> otherTenant = upload(token(TENANT_B, applicationId), applicationId, body);
        HttpResponse<String> otherApp = upload(token(TENANT_A, otherApplication), otherApplication, body);

        assertThat(otherTenant.statusCode()).isEqualTo(201);
        assertThat(otherApp.statusCode()).isEqualTo(201);
        assertThat(json.readTree(otherTenant.body()).get("documentId").asString()).isNotEqualTo(original);
        assertThat(json.readTree(otherApp.body()).get("documentId").asString()).isNotEqualTo(original);
        assertThat(otherTenant.body()).doesNotContain(original);
        assertThat(otherApp.body()).doesNotContain(original);
    }

    @Test
    void legacyResumeWithoutChecksum_is409_neverAReplay() throws Exception {
        UUID applicationId = UUID.randomUUID();
        DocumentMetadata legacy = new DocumentMetadata();
        legacy.setId(UUID.randomUUID());
        legacy.setTenantId(TENANT_A);
        legacy.setOwnerType("APPLICATION");
        legacy.setOwnerId(applicationId.toString());
        legacy.setDocumentType(DocumentType.RESUME);
        legacy.setOriginalFilename("legacy.pdf");
        legacy.setStorageKey("tenants/" + TENANT_A + "/applications/" + applicationId + "/documents/legacy.pdf");
        legacy.setContentType("application/pdf");
        legacy.setFileSize(10L);
        legacy.setChecksum(null);
        repository.saveAndFlush(legacy);

        HttpResponse<String> response = upload(token(TENANT_A, applicationId), applicationId,
                body("cv.pdf", ResumeSamples.pdf("x")));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo("DOCUMENT_ALREADY_EXISTS");
        assertThat(response.body()).doesNotContain(legacy.getId().toString());
        assertThat(resumes(TENANT_A, applicationId)).hasSize(1);
        assertThat(storedFiles(TENANT_A, applicationId)).isEmpty();
    }

    @Test
    void concurrentIdenticalRetries_storeOnce_andEverySuccessCarriesTheSameId() throws Exception {
        UUID applicationId = UUID.randomUUID();
        int attempts = 10;
        String body = body("cv.pdf", ResumeSamples.pdf("identical"));
        ExecutorService pool = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<HttpResponse<String>> responses = new ArrayList<>();
        try {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                String token = token(TENANT_A, applicationId);
                futures.add(pool.submit(() -> {
                    start.await();
                    return upload(token, applicationId, body);
                }));
            }
            start.countDown();
            for (Future<HttpResponse<String>> future : futures) {
                responses.add(future.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        List<Integer> statuses = responses.stream().map(HttpResponse::statusCode).toList();
        assertThat(Collections.frequency(statuses, 201)).as("statuses %s", statuses).isEqualTo(1);
        assertThat(statuses).allMatch(status -> status == 201 || status == 200 || status == 409);
        String created = responses.stream().filter(r -> r.statusCode() == 201)
                .map(r -> json.readTree(r.body()).get("documentId").asString()).findFirst().orElseThrow();
        for (HttpResponse<String> response : responses) {
            JsonNode node = json.readTree(response.body());
            if (response.statusCode() == 200) {
                assertThat(node.get("documentId").asString()).isEqualTo(created);
            } else if (response.statusCode() == 409) {
                assertThat(node.get("code").asString()).isEqualTo("UPLOAD_IN_PROGRESS");
            }
        }
        assertThat(resumes(TENANT_A, applicationId)).hasSize(1);
        assertThat(storedFiles(TENANT_A, applicationId)).hasSize(1);
    }

    // ===================================================== lock never waits

    @Test
    void whileTheLockIsHeld_aBurstLargerThanThePoolFailsFast_andOtherTrafficStillGetsConnections() throws Exception {
        UUID applicationId = UUID.randomUUID();
        int burst = 25; // more than Hikari's default pool of 10
        ExecutorService pool = Executors.newFixedThreadPool(burst + 1);
        try (Connection holder = dataSource.getConnection()) {
            holdResumeLock(holder, TENANT_A, applicationId);

            CountDownLatch start = new CountDownLatch(1);
            List<Future<HttpResponse<String>>> uploads = new ArrayList<>();
            for (int i = 0; i < burst; i++) {
                String token = token(TENANT_A, applicationId);
                uploads.add(pool.submit(() -> {
                    start.await();
                    return upload(token, applicationId, body("cv.pdf", ResumeSamples.pdf("busy")), Duration.ofSeconds(20));
                }));
            }
            Future<HttpResponse<String>> otherTraffic = pool.submit(() -> {
                start.await();
                return send(HttpRequest.newBuilder(uri("/api/v1/documents/owners/APPLICATION/" + UUID.randomUUID()))
                        .timeout(Duration.ofSeconds(20))
                        .header("Authorization", "Bearer " + staffJwt(TENANT_A, List.of("candidate.view")))
                        .GET().build());
            });

            long started = System.nanoTime();
            start.countDown();
            for (Future<HttpResponse<String>> upload : uploads) {
                HttpResponse<String> response = upload.get(30, TimeUnit.SECONDS);
                assertThat(response.statusCode()).isEqualTo(409);
                assertThat(json.readTree(response.body()).get("code").asString()).isEqualTo("UPLOAD_IN_PROGRESS");
                assertThat(response.headers().firstValue("Retry-After")).contains("1");
            }
            assertThat(otherTraffic.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            // Every request returned while the lock was STILL held: none waited for it.
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(15));
            assertThat(resumes(TENANT_A, applicationId)).isEmpty();
            assertThat(storedFiles(TENANT_A, applicationId)).isEmpty();

            holder.rollback();
        } finally {
            pool.shutdownNow();
        }

        // The holder ended without storing anything: the slot is free again.
        assertThat(upload(token(TENANT_A, applicationId), applicationId, body("cv.pdf", ResumeSamples.pdf("after")))
                .statusCode()).isEqualTo(201);
    }

    @Test
    void lockIsReleasedAfterSuccessDuplicateAndFailure_soRetriesGetTheRightAnswer() throws Exception {
        UUID applicationId = UUID.randomUUID();

        // Failure AFTER the lock was taken: a regular file where the application's
        // storage directory must go makes the storage write fail inside the transaction.
        Path blocker = Path.of(storageRoot, "tenants", TENANT_A, "applications", applicationId.toString());
        Files.createDirectories(blocker.getParent());
        Files.writeString(blocker, "not a directory");
        try {
            assertThat(upload(token(TENANT_A, applicationId), applicationId, body("cv.pdf", ResumeSamples.pdf("f")))
                    .statusCode()).isEqualTo(500);
            assertThat(resumes(TENANT_A, applicationId)).isEmpty();
        } finally {
            Files.delete(blocker);
        }

        // The failed request's rollback released the lock: the retry gets the slot.
        assertThat(upload(token(TENANT_A, applicationId), applicationId, body("cv.pdf", ResumeSamples.pdf("ok")))
                .statusCode()).isEqualTo(201);

        // After the success, and again after a duplicate: never "in progress", always "already exists".
        for (int i = 0; i < 2; i++) {
            HttpResponse<String> again = upload(token(TENANT_A, applicationId), applicationId,
                    body("cv.pdf", ResumeSamples.pdf("again-" + i)));
            assertThat(again.statusCode()).isEqualTo(409);
            assertThat(json.readTree(again.body()).get("code").asString()).isEqualTo("DOCUMENT_ALREADY_EXISTS");
        }
        assertThat(resumes(TENANT_A, applicationId)).hasSize(1);
        assertThat(storedFiles(TENANT_A, applicationId)).hasSize(1);
    }

    @Test
    void heldLockForOneApplication_doesNotBlockAnotherApplicationOrTenant() throws Exception {
        UUID busy = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        try (Connection holder = dataSource.getConnection()) {
            holdResumeLock(holder, TENANT_A, busy);

            assertThat(upload(token(TENANT_A, other), other, body("cv.pdf", ResumeSamples.pdf("o"))).statusCode())
                    .isEqualTo(201);
            assertThat(upload(token(TENANT_B, busy), busy, body("cv.pdf", ResumeSamples.pdf("b"))).statusCode())
                    .isEqualTo(201);
            assertThat(upload(token(TENANT_A, busy), busy, body("cv.pdf", ResumeSamples.pdf("a"))).statusCode())
                    .isEqualTo(409);

            holder.rollback();
        }
    }

    /** Takes the same transaction-scoped lock the upload uses, on a separate connection, until rollback. */
    private static void holdResumeLock(Connection connection, String tenantId, UUID applicationId) throws Exception {
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
            statement.setString(1, "document-service:application-resume:" + tenantId + ":" + applicationId);
            statement.execute();
        }
    }

    // ===================================================== nothing else open

    @Test
    void everyOtherInternalRoute_isDenied_evenWithAValidToken() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String token = "Bearer " + token(TENANT_A, applicationId);

        for (HttpRequest request : List.of(
                HttpRequest.newBuilder(uri(PATH.formatted(applicationId))).header("Authorization", token).GET().build(),
                HttpRequest.newBuilder(uri(PATH.formatted(applicationId))).header("Authorization", token).DELETE().build(),
                HttpRequest.newBuilder(uri(PATH.formatted(applicationId))).header("Authorization", token)
                        .header("Content-Type", "application/json")
                        .PUT(HttpRequest.BodyPublishers.ofString(body("cv.pdf", ResumeSamples.pdf("x")))).build(),
                HttpRequest.newBuilder(uri("/internal/v1/documents/" + UUID.randomUUID())).header("Authorization", token).GET().build(),
                HttpRequest.newBuilder(uri("/internal/v1/applications/" + applicationId + "/documents"))
                        .header("Authorization", token).GET().build())) {
            assertThat(send(request).statusCode()).as(request.method() + " " + request.uri().getPath()).isEqualTo(403);
        }
    }

    // ================================================================= logging

    @Test
    void tokensAndFileContent_neverReachTheLogs(CapturedOutput output) throws Exception {
        UUID applicationId = UUID.randomUUID();
        String marker = "LOG-CANARY-" + UUID.randomUUID();
        String token = token(TENANT_A, applicationId);
        String data = ResumeSamples.base64(ResumeSamples.pdf(marker));
        String body = "{\"originalFilename\":\"" + marker + ".pdf\",\"data\":\"" + data + "\"}";

        upload(token, applicationId, body);
        upload(token, applicationId, body); // 200 replay path
        upload(token, applicationId, "{\"originalFilename\":\"x.pdf\",\"data\":\""
                + ResumeSamples.base64(ResumeSamples.text()) + "\"}"); // 415 path
        upload(ServiceTokens.builder(FOREIGN_KEYS.getPrivate(), TENANT_A, applicationId).build(), applicationId, body);

        String logs = output.getAll();
        assertThat(logs).doesNotContain(token);
        assertThat(logs).doesNotContain(token.split("\\.")[2]);
        assertThat(logs).doesNotContain(data);
        assertThat(logs).doesNotContain(marker);
    }

    // ======================================== existing JWT API, real Tomcat

    @Test
    void jwtFilter_isNotRegisteredAsAPlainServletFilter() {
        List<FilterRegistrationBean<?>> registrations = context.getBeansOfType(FilterRegistrationBean.class).values()
                .stream()
                .<FilterRegistrationBean<?>>map(bean -> bean)
                .filter(bean -> bean.getFilter() instanceof JwtAuthenticationFilter)
                .toList();

        assertThat(registrations).hasSize(1);
        assertThat(registrations.get(0).isEnabled()).isFalse();
        assertThat(context.getBeansOfType(Filter.class).values())
                .noneMatch(filter -> filter instanceof ServiceTokenAuthenticationFilter);
    }

    @Test
    void staffJwtUploadAndDownload_stillWorkThroughRealTomcat_andStillEnforceOwnerPermissions() throws Exception {
        String ownerId = "jwt-regression-" + UUID.randomUUID();
        String uploadBody = """
                {"ownerType":"APPLICATION","ownerId":"%s","documentType":"RESUME",
                 "originalFilename":"resume.txt","contentType":"text/plain","data":"%s"}
                """.formatted(ownerId, ResumeSamples.base64("hello".getBytes()));

        HttpResponse<String> denied = send(HttpRequest.newBuilder(uri("/api/v1/documents"))
                .header("Authorization", "Bearer " + staffJwt(TENANT_A, List.of("candidate.view")))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(uploadBody)).build());
        HttpResponse<String> anonymous = send(HttpRequest.newBuilder(uri("/api/v1/documents"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(uploadBody)).build());
        HttpResponse<String> created = send(HttpRequest.newBuilder(uri("/api/v1/documents"))
                .header("Cookie", "auth_access=" + staffJwt(TENANT_A, List.of("candidate.edit")))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(uploadBody)).build());

        assertThat(denied.statusCode()).isEqualTo(403);
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(created.statusCode()).isEqualTo(201);

        String documentId = json.readTree(created.body()).get("documentId").asString();
        HttpResponse<String> download = send(HttpRequest.newBuilder(uri("/api/v1/documents/" + documentId + "/download"))
                .header("Authorization", "Bearer " + staffJwt(TENANT_A, List.of("candidate.view"))).GET().build());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo("hello");

        assertThat(send(HttpRequest.newBuilder(uri("/actuator/health")).GET().build()).statusCode()).isEqualTo(200);
    }

    // ================================================================ helpers

    private String token(String tenantId, UUID applicationId) {
        return ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), tenantId, applicationId).build();
    }

    private static String body(String filename, byte[] data) {
        return "{\"originalFilename\":\"" + filename + "\",\"data\":\"" + ResumeSamples.base64(data) + "\"}";
    }

    private HttpResponse<String> upload(String token, UUID applicationId, String body) throws Exception {
        return upload(token, applicationId, body, Duration.ofSeconds(60));
    }

    private HttpResponse<String> upload(String token, UUID applicationId, String body, Duration timeout) throws Exception {
        return post(applicationId, body, Map.of("Authorization", "Bearer " + token), timeout);
    }

    private HttpResponse<String> post(UUID applicationId, String body, Map<String, String> headers) throws Exception {
        return post(applicationId, body, headers, Duration.ofSeconds(60));
    }

    private HttpResponse<String> post(UUID applicationId, String body, Map<String, String> headers, Duration timeout)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(PATH.formatted(applicationId)))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(request::header);
        return send(request.build());
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private void assertRefused(HttpResponse<String> response, int status, UUID applicationId) {
        assertThat(response.statusCode()).as("status (body %s)", response.body()).isEqualTo(status);
        assertThat(resumes(TENANT_A, applicationId)).isEmpty();
        assertThat(storedFiles(TENANT_A, applicationId)).isEmpty();
    }

    private List<DocumentMetadata> resumes(String tenantId, UUID applicationId) {
        return repository.findAllByTenantIdAndOwnerTypeAndOwnerId(tenantId, "APPLICATION", applicationId.toString());
    }

    private List<Path> storedFiles(String tenantId, UUID applicationId) {
        Path dir = Path.of(storageRoot, "tenants", tenantId, "applications", applicationId.toString(), "documents");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String staffJwt(String tenantId, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject("7")
                .claim("username", "staff.user")
                .claim("userType", "recruiter")
                .claim("tenantId", tenantId)
                .claim("permissions", permissions)
                .claim("type", "access")
                .issuedAt(new Date(now))
                .expiration(new Date(now + 5 * 60 * 1000))
                .signWith(StaffJwtKey.KEYS.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    /** The Auth Service access-token key for this test; never the Application Service key. */
    @TestConfiguration
    static class StaffJwtKey {

        static final KeyPair KEYS = ServiceTokens.rsa();

        @Bean
        @Primary
        PublicKey testAuthJwtPublicKey() {
            return KEYS.getPublic();
        }
    }
}
