package com.handigital.talenthiring.applicationservice.resume;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.ApplicationResumeUploadEvent;
import com.handigital.talenthiring.applicationservice.entity.ApplicationResumeUploadEvent.Status;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationResumeUploadOutboxRepository;
import com.handigital.talenthiring.applicationservice.service.ApplicationResumeUploadOutbox;
import com.handigital.talenthiring.applicationservice.service.ApplicationResumeUploadRelay;
import com.handigital.talenthiring.applicationservice.service.ResumeUploadOutboxStore;
import com.handigital.talenthiring.applicationservice.service.ResumeUploadOutboxStore.ClaimedUpload;
import com.handigital.talenthiring.applicationservice.service.ResumeUploadRelayScheduler;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * F2: the durable resume upload outbox against real PostgreSQL and a
 * loopback fake document-service that implements the real contract — 201 for
 * new bytes, 200 + replayed for the same bytes again, 409 for different bytes.
 *
 * Proves: the producer only writes inside the creating transaction and rolls
 * back with it; the relay reloads the committed application by (id, tenant)
 * and binds the token to it; success sets the application's resume and
 * clears the bytes; a lost response is recovered as the SAME document; every
 * error class lands where it should; claims never overlap; stale rows expire;
 * the relay is off by default; and no filename or content reaches the logs.
 * Signing keys are generated per run.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class ResumeUploadOutboxIntegrationTest {

    private static final String TENANT = "resume-outbox-tenant";
    private static final String OTHER_TENANT = "resume-outbox-other";
    private static final KeyPair SIGNING_KEYS = rsa();

    enum Behaviour { CONTRACT, LOSE_FIRST_RESPONSE, IN_PROGRESS, SCAN_UNAVAILABLE, SERVER_ERROR, CONFLICT,
        TOO_LARGE, UNSUPPORTED, MALWARE, SLOW, NEW_ID_ALWAYS }

    private static final AtomicReference<Behaviour> BEHAVIOUR = new AtomicReference<>(Behaviour.CONTRACT);
    private static final List<Map<String, String>> CALLS = new CopyOnWriteArrayList<>();
    /** The fake document-service's store: application -> (sha256 -> documentId). */
    private static final Map<String, Map<String, String>> STORED = new ConcurrentHashMap<>();
    private static final HttpServer FAKE = startFake();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("test-support.downstream-stubs", () -> "true");
        registry.add("document-service.base-url", () -> "http://127.0.0.1:" + FAKE.getAddress().getPort());
        registry.add("application-service.service-token.private-key", () -> privatePem(SIGNING_KEYS));
        registry.add("application.resume-upload.read-timeout", () -> "1s");
        registry.add("application.resume-upload.relay.max-attempts", () -> "3");
    }

    @AfterAll
    static void stopFake() {
        FAKE.stop(0);
    }

    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private ApplicationResumeUploadOutboxRepository outboxRepository;
    @Autowired private ApplicationResumeUploadOutbox outbox;
    @Autowired private ApplicationResumeUploadRelay relay;
    @Autowired private ResumeUploadOutboxStore store;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ApplicationContext context;

    @MockitoBean private CandidateServiceClient candidateServiceClient;
    @MockitoBean private JobServiceClient jobServiceClient;

    private final List<UUID> created = new ArrayList<>();

    @BeforeEach
    void reset() {
        BEHAVIOUR.set(Behaviour.CONTRACT);
        CALLS.clear();
        STORED.clear();
        jdbc.update("delete from application_resume_upload_outbox");
    }

    @AfterEach
    void cleanUp() {
        applicationRepository.deleteAllById(created);
        created.clear();
    }

    // ============================================================== producer

    @Test
    void enqueueRollsBackWithTheApplication() {
        UUID[] id = new UUID[1];
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Application application = newApplication(TENANT);
            id[0] = application.getId();
            outbox.enqueue(application, "cv.pdf", pdf("rollback"));
            status.setRollbackOnly();
        });

        assertThat(applicationRepository.findById(id[0])).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from application_resume_upload_outbox", Integer.class)).isZero();
    }

    @Test
    void enqueueOutsideATransaction_isRefused() {
        Application application = committedApplication(TENANT);

        assertThatThrownBy(() -> outbox.enqueue(application, "cv.pdf", pdf("x")))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(outboxRepository.findByTenantIdAndApplicationId(TENANT, application.getId())).isEmpty();
    }

    @Test
    void enqueue_rejectsEmptyOversizedForeignTenantAndSecondResume_beforeWritingBytes() {
        Application application = committedApplication(TENANT);

        assertThatThrownBy(() -> inTransaction(() -> outbox.enqueue(application, "cv.pdf", new byte[0])))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> inTransaction(() -> outbox.enqueue(application, "cv.pdf",
                new byte[ApplicationResumeUploadOutbox.MAX_RESUME_BYTES + 1])))
                .isInstanceOf(IllegalArgumentException.class);
        // Same id, another tenant: the producer reloads by (id, tenant) and finds nothing.
        Application impostor = org.mockito.Mockito.mock(Application.class);
        org.mockito.Mockito.when(impostor.getId()).thenReturn(application.getId());
        org.mockito.Mockito.when(impostor.getTenantId()).thenReturn(OTHER_TENANT);
        assertThatThrownBy(() -> inTransaction(() -> outbox.enqueue(impostor, "cv.pdf", pdf("x"))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(outboxRepository.findByTenantIdAndApplicationId(TENANT, application.getId())).isEmpty();

        inTransaction(() -> outbox.enqueue(application, "cv.pdf", pdf("first")));
        assertThatThrownBy(() -> inTransaction(() -> outbox.enqueue(application, "cv.pdf", pdf("second"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void queuedRow_holdsTheBytesWhilePending_withTenantAndApplicationFromTheDatabase() {
        Application application = queued(TENANT, "../../etc/Jane CV.pdf", pdf("queued"));

        ApplicationResumeUploadEvent row = row(application);
        assertThat(row.getStatus()).isEqualTo(Status.PENDING);
        assertThat(row.getTenantId()).isEqualTo(TENANT);
        assertThat(row.getOriginalFilename()).isEqualTo("Jane CV.pdf");
        assertThat(row.getContent()).isEqualTo(pdf("queued"));
        assertThat(row.getContentSha256()).isEqualTo(sha256(pdf("queued")));
        assertThat(row.getContentSize()).isEqualTo(pdf("queued").length);
    }

    // ================================================================= relay

    @Test
    void success_setsTheApplicationsResume_marksDelivered_andClearsTheBytes() throws Exception {
        Application application = queued(TENANT, "cv.pdf", pdf("ok"));

        ApplicationResumeUploadRelay.RunSummary summary = relay.runOnce(OffsetDateTime.now());

        assertThat(summary.delivered()).isEqualTo(1);
        ApplicationResumeUploadEvent row = row(application);
        assertThat(row.getStatus()).isEqualTo(Status.DELIVERED);
        assertThat(row.getContent()).isNull();
        assertThat(row.getDocumentId()).isNotNull();
        assertThat(applicationRepository.findById(application.getId()).orElseThrow().getResumeDocumentId())
                .isEqualTo(row.getDocumentId());

        // The token is bound to the application as the DATABASE has it.
        assertThat(CALLS).hasSize(1);
        Claims claims = Jwts.parser().verifyWith(SIGNING_KEYS.getPublic()).build()
                .parseSignedClaims(CALLS.getFirst().get("authorization").substring(7)).getPayload();
        assertThat(claims.getAudience()).containsExactly("document-service");
        assertThat(claims.get("scope", String.class)).isEqualTo("document.application-resume:write");
        assertThat(claims.get("tenantId", String.class)).isEqualTo(TENANT);
        assertThat(claims.get("eventId", String.class)).isEqualTo(application.getId().toString());
        assertThat(CALLS.getFirst().get("path")).isEqualTo("/internal/v1/applications/" + application.getId() + "/resume");
        assertThat(CALLS.getFirst().get("fields")).isEqualTo("[data, originalFilename]");

        // Nothing left to do.
        assertThat(relay.runOnce(OffsetDateTime.now()).claimed()).isZero();
    }

    @Test
    void lostResponse_isRecoveredAsTheSameDocument_neverADuplicate() {
        BEHAVIOUR.set(Behaviour.LOSE_FIRST_RESPONSE);
        Application application = queued(TENANT, "cv.pdf", pdf("lost"));

        relay.runOnce(OffsetDateTime.now());
        ApplicationResumeUploadEvent afterLoss = row(application);
        assertThat(afterLoss.getStatus()).isEqualTo(Status.PENDING);
        assertThat(afterLoss.getContent()).isNotNull();
        assertThat(STORED.get(application.getId().toString())).hasSize(1);

        relay.runOnce(afterLoss.getNextAttemptAt().plusSeconds(1));

        ApplicationResumeUploadEvent recovered = row(application);
        assertThat(recovered.getStatus()).isEqualTo(Status.DELIVERED);
        assertThat(recovered.getAttempts()).isEqualTo(2);
        String storedId = STORED.get(application.getId().toString()).values().iterator().next();
        assertThat(recovered.getDocumentId().toString()).isEqualTo(storedId);
        assertThat(STORED.get(application.getId().toString())).hasSize(1);
        assertThat(applicationRepository.findById(application.getId()).orElseThrow().getResumeDocumentId().toString())
                .isEqualTo(storedId);
    }

    @Test
    void transientFailures_areRetriedWithBackoff_keepingTheBytes_untilExhausted() {
        for (Behaviour transientFailure : List.of(Behaviour.IN_PROGRESS, Behaviour.SCAN_UNAVAILABLE,
                Behaviour.SERVER_ERROR, Behaviour.SLOW)) {
            jdbc.update("delete from application_resume_upload_outbox");
            BEHAVIOUR.set(transientFailure);
            Application application = queued(TENANT, "cv.pdf", pdf("transient-" + transientFailure));

            OffsetDateTime now = OffsetDateTime.now();
            relay.runOnce(now);
            ApplicationResumeUploadEvent first = row(application);
            assertThat(first.getStatus()).as(transientFailure.name()).isEqualTo(Status.PENDING);
            assertThat(first.getAttempts()).isEqualTo(1);
            assertThat(first.getContent()).isNotNull();
            assertThat(Duration.between(now, first.getNextAttemptAt())).isBetween(Duration.ofSeconds(4), Duration.ofSeconds(8));

            relay.runOnce(first.getNextAttemptAt().plusSeconds(1));
            ApplicationResumeUploadEvent second = row(application);
            relay.runOnce(second.getNextAttemptAt().plusSeconds(1));

            ApplicationResumeUploadEvent exhausted = row(application);
            assertThat(exhausted.getStatus()).as(transientFailure.name()).isEqualTo(Status.FAILED);
            assertThat(exhausted.getLastErrorCode()).startsWith("RETRY_EXHAUSTED_");
            assertThat(exhausted.getContent()).isNull();
            assertThat(applicationRepository.findById(application.getId()).orElseThrow().getResumeDocumentId()).isNull();
        }
    }

    @Test
    void terminalRejections_failAtOnce_andClearTheBytes() {
        Map<Behaviour, String> expected = Map.of(
                Behaviour.CONFLICT, "DOCUMENT_ALREADY_EXISTS",
                Behaviour.TOO_LARGE, "TOO_LARGE",
                Behaviour.UNSUPPORTED, "UNSUPPORTED_CONTENT",
                Behaviour.MALWARE, "MALWARE_DETECTED");
        expected.forEach((behaviour, code) -> {
            jdbc.update("delete from application_resume_upload_outbox");
            BEHAVIOUR.set(behaviour);
            Application application = queued(TENANT, "cv.pdf", pdf("terminal-" + behaviour));

            relay.runOnce(OffsetDateTime.now());

            ApplicationResumeUploadEvent row = row(application);
            assertThat(row.getStatus()).as(behaviour.name()).isEqualTo(Status.FAILED);
            assertThat(row.getLastErrorCode()).isEqualTo(code);
            assertThat(row.getAttempts()).isEqualTo(1);
            assertThat(row.getContent()).isNull();
            assertThat(applicationRepository.findById(application.getId()).orElseThrow().getResumeDocumentId()).isNull();
        });
    }

    @Test
    void rowWhoseTenantDoesNotMatchTheApplication_failsWithoutAnyUploadOrToken() {
        Application application = committedApplication(TENANT);
        jdbc.update("""
                insert into application_resume_upload_outbox
                    (id, tenant_id, application_id, original_filename, content, content_size, content_sha256,
                     status, attempts, next_attempt_at)
                -- Due well in the past: the database clock (Testcontainers VM) may run ahead of the JVM's.
                values (?, ?, ?, 'cv.pdf', ?, ?, ?, 'PENDING', 0, now() - interval '1 hour')
                """, UUID.randomUUID(), OTHER_TENANT, application.getId(), pdf("foreign"), pdf("foreign").length,
                sha256(pdf("foreign")));

        relay.runOnce(OffsetDateTime.now());

        assertThat(CALLS).isEmpty();
        String status = jdbc.queryForObject(
                "select status || ':' || last_error_code from application_resume_upload_outbox where application_id = ?",
                String.class, application.getId());
        assertThat(status).isEqualTo("FAILED:APPLICATION_NOT_FOUND");
        assertThat(jdbc.queryForObject("select count(*) from application_resume_upload_outbox where content is not null",
                Integer.class)).isZero();
    }

    @Test
    void applicationThatAlreadyHoldsADifferentResume_isNeverOverwritten() {
        BEHAVIOUR.set(Behaviour.NEW_ID_ALWAYS);
        Application application = queued(TENANT, "cv.pdf", pdf("other"));
        UUID existing = UUID.randomUUID();
        jdbc.update("update applications set resume_document_id = ? where id = ?", existing, application.getId());

        relay.runOnce(OffsetDateTime.now());

        assertThat(row(application).getStatus()).isEqualTo(Status.FAILED);
        assertThat(row(application).getLastErrorCode()).isEqualTo("APPLICATION_RESUME_CONFLICT");
        assertThat(row(application).getContent()).isNull();
        assertThat(applicationRepository.findById(application.getId()).orElseThrow().getResumeDocumentId())
                .isEqualTo(existing);
    }

    @Test
    void concurrentClaims_neverOverlap() throws Exception {
        List<UUID> queuedIds = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            queuedIds.add(queued(TENANT, "cv.pdf", pdf("claim-" + i)).getId());
        }
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<List<ClaimedUpload>> a = pool.submit(() -> { start.await(); return store.claimDue(OffsetDateTime.now()); });
            Future<List<ClaimedUpload>> b = pool.submit(() -> { start.await(); return store.claimDue(OffsetDateTime.now()); });
            start.countDown();
            List<UUID> first = a.get(30, TimeUnit.SECONDS).stream().map(ClaimedUpload::applicationId).toList();
            List<UUID> second = b.get(30, TimeUnit.SECONDS).stream().map(ClaimedUpload::applicationId).toList();

            assertThat(first).doesNotContainAnyElementsOf(second);
            assertThat(Set.copyOf(first).size()).isEqualTo(first.size());
            assertThat(Set.copyOf(second).size()).isEqualTo(second.size());
            List<UUID> union = new ArrayList<>(first);
            union.addAll(second);
            assertThat(union).containsExactlyInAnyOrderElementsOf(queuedIds);
        } finally {
            pool.shutdownNow();
        }
        // Claimed rows are reserved for the claim timeout: an immediate third claim gets none of them.
        assertThat(store.claimDue(OffsetDateTime.now())).isEmpty();
    }

    @Test
    void housekeeping_expiresStalePendingRows_deletesOldDeliveredRows_andKeepsFailedRows() {
        Application stale = queued(TENANT, "cv.pdf", pdf("stale"));
        jdbc.update("update application_resume_upload_outbox set created_at = now() - interval '4 days' where application_id = ?",
                stale.getId());
        Application delivered = queued(TENANT, "cv.pdf", pdf("delivered"));
        relay.runOnce(OffsetDateTime.now()); // stale expires; delivered goes through
        jdbc.update("update application_resume_upload_outbox set delivered_at = now() - interval '31 days' where application_id = ?",
                delivered.getId());

        ApplicationResumeUploadRelay.RunSummary summary = relay.runOnce(OffsetDateTime.now());

        assertThat(summary.deleted()).isEqualTo(1);
        assertThat(outboxRepository.findByTenantIdAndApplicationId(TENANT, delivered.getId())).isEmpty();
        ApplicationResumeUploadEvent expired = row(stale);
        assertThat(expired.getStatus()).isEqualTo(Status.FAILED);
        assertThat(expired.getLastErrorCode()).isEqualTo("EXPIRED");
        assertThat(expired.getContent()).isNull();
        assertThat(CALLS).hasSize(1); // the stale row was never uploaded
    }

    @Test
    void relayIsOffByDefault() {
        assertThat(context.getBeansOfType(ResumeUploadRelayScheduler.class)).isEmpty();
    }

    @Test
    void schemaRefusesBytesOnATerminalRow() {
        Application application = queued(TENANT, "cv.pdf", pdf("schema"));
        assertThatThrownBy(() -> jdbc.update(
                "update application_resume_upload_outbox set status = 'FAILED', failed_at = now() where application_id = ?",
                application.getId()))
                .hasMessageContaining("ck_rau_outbox_content_lifecycle");
    }

    @Test
    void filenamesAndContentNeverReachTheLogs(CapturedOutput output) {
        String marker = "LOG-CANARY-" + UUID.randomUUID();
        Application ok = queued(TENANT, marker + ".pdf", pdf(marker));
        relay.runOnce(OffsetDateTime.now());
        BEHAVIOUR.set(Behaviour.MALWARE);
        Application bad = queued(TENANT, marker + "-2.pdf", pdf(marker + "-2"));
        relay.runOnce(OffsetDateTime.now());

        assertThat(row(ok).getStatus()).isEqualTo(Status.DELIVERED);
        assertThat(row(bad).getStatus()).isEqualTo(Status.FAILED);
        assertThat(output.getAll()).doesNotContain(marker);
        assertThat(output.getAll()).doesNotContain(Base64.getEncoder().encodeToString(pdf(marker)));
    }

    // =============================================================== helpers

    private Application queued(String tenant, String filename, byte[] content) {
        Application[] holder = new Application[1];
        inTransaction(() -> {
            holder[0] = newApplication(tenant);
            outbox.enqueue(holder[0], filename, content);
        });
        return holder[0];
    }

    private Application committedApplication(String tenant) {
        Application[] holder = new Application[1];
        inTransaction(() -> holder[0] = newApplication(tenant));
        return holder[0];
    }

    private Application newApplication(String tenant) {
        Application application = new Application();
        application.setCandidateId(4242);
        application.setTenantId(tenant);
        application.setJobId(UUID.randomUUID());
        application.setSource("RESUME_OUTBOX_TEST");
        application.setStatus("SCREENING");
        Application saved = applicationRepository.save(application);
        created.add(saved.getId());
        return saved;
    }

    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
    }

    private ApplicationResumeUploadEvent row(Application application) {
        return outboxRepository.findByTenantIdAndApplicationId(application.getTenantId(), application.getId())
                .orElseThrow();
    }

    private static byte[] pdf(String marker) {
        return ("%PDF-1.4\n% " + marker + "\n%%EOF\n").getBytes(StandardCharsets.US_ASCII);
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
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

    /** PKCS#8 PEM of a key generated for this run; the source holds no PEM block, only its type. */
    private static String privatePem(KeyPair keys) {
        return pem("PRIVATE KEY", keys.getPrivate().getEncoded());
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    /** A document-service stand-in that keeps its own store so replays behave like the real one. */
    private static HttpServer startFake() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            JsonMapper json = new JsonMapper();
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/internal/v1/applications/", exchange -> {
                try {
                    String path = exchange.getRequestURI().getPath();
                    String applicationId = path.split("/")[4];
                    JsonNode body = json.readTree(exchange.getRequestBody().readAllBytes());
                    List<String> fields = new ArrayList<>(body.propertyNames());
                    java.util.Collections.sort(fields);
                    CALLS.add(Map.of("path", path,
                            "authorization", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")),
                            "fields", fields.toString()));
                    String sha = sha256(Base64.getDecoder().decode(body.get("data").asString()));
                    Behaviour behaviour = BEHAVIOUR.get();
                    int status;
                    String response;
                    switch (behaviour) {
                        case IN_PROGRESS -> { status = 409; response = "{\"code\":\"UPLOAD_IN_PROGRESS\"}"; }
                        case SCAN_UNAVAILABLE -> { status = 503; response = "{\"code\":\"SCAN_UNAVAILABLE\"}"; }
                        case SERVER_ERROR -> { status = 500; response = "{}"; }
                        case CONFLICT -> { status = 409; response = "{\"code\":\"DOCUMENT_ALREADY_EXISTS\"}"; }
                        case TOO_LARGE -> { status = 413; response = "{}"; }
                        case UNSUPPORTED -> { status = 415; response = "{}"; }
                        case MALWARE -> { status = 422; response = "{\"code\":\"MALWARE_DETECTED\"}"; }
                        case SLOW -> {
                            Thread.sleep(2500);
                            status = 201;
                            response = "{\"documentId\":\"" + UUID.randomUUID() + "\"}";
                        }
                        case NEW_ID_ALWAYS -> { status = 201; response = "{\"documentId\":\"" + UUID.randomUUID() + "\"}"; }
                        default -> {
                            Map<String, String> byContent = STORED.computeIfAbsent(applicationId, k -> new ConcurrentHashMap<>());
                            String existing = byContent.get(sha);
                            if (existing != null) {
                                status = 200;
                                response = "{\"documentId\":\"" + existing + "\",\"replayed\":true}";
                            } else if (!byContent.isEmpty()) {
                                status = 409;
                                response = "{\"code\":\"DOCUMENT_ALREADY_EXISTS\"}";
                            } else {
                                String id = UUID.randomUUID().toString();
                                byContent.put(sha, id);
                                if (behaviour == Behaviour.LOSE_FIRST_RESPONSE) {
                                    // Stored, but the caller never hears about it.
                                    status = 502;
                                    response = "{}";
                                } else {
                                    status = 201;
                                    response = "{\"documentId\":\"" + id + "\"}";
                                }
                            }
                        }
                    }
                    byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, bytes.length);
                    exchange.getResponseBody().write(bytes);
                } catch (Exception e) {
                    exchange.sendResponseHeaders(500, -1);
                } finally {
                    exchange.close();
                }
            });
            server.start();
            return server;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
