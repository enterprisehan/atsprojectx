package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The candidate portal's job details, end to end through application-service
 * (real DB, real signed candidate JWTs, full filter chain) against a fake
 * job-service that serves job-service's candidate-safe view
 * ({@code CandidateJobView} JSON, skills as {@code requiredSkills}).
 *
 * The job is looked up only for an application the candidate owns, with
 * application-service's own service token (never the candidate's), and the
 * portal receives the job's required skills and no salary budget.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CandidatePortalJobViewIntegrationTest.TestJwtConfiguration.class)
class CandidatePortalJobViewIntegrationTest {

    private static final String TENANT = "portal-job-view";
    private static final int OWN_CANDIDATE = 601;
    private static final int OTHER_CANDIDATE = 602;

    private static final List<Map<String, String>> JOB_SERVICE_CALLS = new CopyOnWriteArrayList<>();
    private static final HttpServer FAKE_JOB_SERVICE = startFakeJobService();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("test-support.downstream-stubs", () -> "true");
        registry.add("job-service.base-url", () -> "http://127.0.0.1:" + FAKE_JOB_SERVICE.getAddress().getPort());
    }

    @AfterAll
    static void stopFake() {
        FAKE_JOB_SERVICE.stop(0);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationRepository applicationRepository;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    private final List<UUID> created = new ArrayList<>();
    private Application own;
    private Application otherCandidates;

    @BeforeEach
    void setUp() {
        JOB_SERVICE_CALLS.clear();
        own = save(OWN_CANDIDATE);
        otherCandidates = save(OTHER_CANDIDATE);
    }

    @AfterEach
    void tearDown() {
        applicationRepository.deleteAllById(created);
        created.clear();
    }

    private Application save(int candidateId) {
        Application application = new Application();
        application.setCandidateId(candidateId);
        application.setTenantId(TENANT);
        application.setJobId(UUID.randomUUID());
        application.setJobTitle("Backend Engineer");
        application.setSource("PORTAL_TEST");
        Application saved = applicationRepository.save(application);
        created.add(saved.getId());
        return saved;
    }

    private static String candidateToken(int candidateId) {
        long now = System.currentTimeMillis();
        return "Bearer " + Jwts.builder()
                .subject("900")
                .claim("type", "access")
                .claim("username", "asha@example.com")
                .claim("userType", "CANDIDATE")
                .claim("tenantId", TENANT)
                .claim("permissions", List.of("candidate_portal.view"))
                .claim("candidateId", candidateId)
                .issuedAt(new Date(now))
                .expiration(new Date(now + 5 * 60 * 1000))
                .signWith(TestJwtConfiguration.KEY_PAIR.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    // ------------------------------------------------------------ own application

    @Test
    void ownApplication_getsTheJobsRequiredSkillsAndRoleDetails_butNoBudget() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", own.getId())
                        .header("Authorization", candidateToken(OWN_CANDIDATE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(own.getId().toString()))
                // job-service sends "requiredSkills"; the portal gets them, not the mustHave fallback.
                .andExpect(jsonPath("$.data.skills").value("Java, Spring Boot"))
                .andExpect(jsonPath("$.data.location").value("Chennai (HYBRID)"))
                .andExpect(jsonPath("$.data.experience").value("3–6 yrs"))
                .andExpect(jsonPath("$.data.shift").value("General"))
                .andExpect(jsonPath("$.data.budget").value(nullValue()));
    }

    @Test
    void ownApplication_looksUpOnlyItsOwnJob_withAnApplicationServiceToken() throws Exception {
        String candidateToken = candidateToken(OWN_CANDIDATE);

        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", own.getId())
                        .header("Authorization", candidateToken))
                .andExpect(status().isOk());

        assertEquals(1, JOB_SERVICE_CALLS.size());
        Map<String, String> call = JOB_SERVICE_CALLS.get(0);
        assertEquals("/internal/v1/jobs/" + own.getJobId() + "/candidate-view", call.get("path"));
        String authorization = call.get("authorization");
        assertNotEquals(candidateToken, authorization, "the candidate's own token must never reach job-service");

        Claims claims = Jwts.parser().verifyWith(applicationServicePublicKey()).build()
                .parseSignedClaims(authorization.substring("Bearer ".length())).getPayload();
        assertEquals("application-service", claims.getIssuer());
        assertEquals("application-service", claims.getSubject());
        assertTrue(claims.getAudience().contains("job-service"));
        assertEquals("service", claims.get("type", String.class));
        assertEquals("job.candidate-view:read", claims.get("scope", String.class));
        assertEquals(TENANT, claims.get("tenantId", String.class));
        assertEquals(own.getId().toString(), claims.get("eventId", String.class));
    }

    // ------------------------------------------------------- nothing else

    @Test
    void jobServiceFailure_returns503ServiceUnavailable_neverIncompleteDetails() throws Exception {
        FAIL_JOB_SERVICE_NEXT.set(true);
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", own.getId())
                        .header("Authorization", candidateToken(OWN_CANDIDATE)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("Service Unavailable"))
                .andExpect(jsonPath("$.message").value("A dependent service could not be reached. Please try again shortly."));
    }

    @Test
    void anotherCandidatesApplication_is404_andNoJobIsLookedUp() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", otherCandidates.getId())
                        .header("Authorization", candidateToken(OWN_CANDIDATE)))
                .andExpect(status().isNotFound());

        assertTrue(JOB_SERVICE_CALLS.isEmpty(), "no job-service call for an application the candidate does not own");
    }

    @Test
    void unrelatedId_is404_andNoJobIsLookedUp() throws Exception {
        // The portal takes an application id, never a job id: an arbitrary UUID
        // (e.g. a job's) matches no application of the candidate.
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", otherCandidates.getJobId())
                        .header("Authorization", candidateToken(OWN_CANDIDATE)))
                .andExpect(status().isNotFound());

        assertTrue(JOB_SERVICE_CALLS.isEmpty());
    }

    // --------------------------------------------------------------- fake

    private static final java.util.concurrent.atomic.AtomicBoolean FAIL_JOB_SERVICE_NEXT =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** Serves the candidate-safe view (as job-service's CandidateJobView serializes it) for any job id. */
    private static HttpServer startFakeJobService() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newFixedThreadPool(4));
            server.createContext("/", exchange -> {
                JOB_SERVICE_CALLS.add(Map.of(
                        "path", exchange.getRequestURI().getPath(),
                        "authorization", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization"))));
                if (FAIL_JOB_SERVICE_NEXT.getAndSet(false)) {
                    respond(exchange, 503, "{\"error\":\"SERVICE_UNAVAILABLE\"}");
                    return;
                }
                String path = exchange.getRequestURI().getPath();
                if (!path.startsWith("/internal/v1/jobs/") || !path.endsWith("/candidate-view")) {
                    respond(exchange, 404, "{\"error\":\"NOT_FOUND\"}");
                    return;
                }
                String jobId = path.substring("/internal/v1/jobs/".length(), path.length() - "/candidate-view".length());
                respond(exchange, 200, "{\"id\":\"" + jobId + "\",\"title\":\"Backend Engineer\","
                        + "\"description\":\"Build and maintain backend services\","
                        + "\"responsibilities\":\"Own the job APIs\",\"mustHave\":\"Strong Java\","
                        + "\"niceToHave\":null,\"employmentType\":\"FULL_TIME\",\"workMode\":\"HYBRID\","
                        + "\"location\":\"Chennai\",\"minExperienceYears\":3,\"maxExperienceYears\":6,"
                        + "\"shiftTimings\":\"General\",\"requiredSkills\":[\"Java\",\"Spring Boot\"],"
                        + "\"preferredSkills\":[\"Kafka\"],\"jdDocumentId\":null}");
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    /** The public half of the bundled DEV/TEST service-token key the tests sign with. */
    private static PublicKey applicationServicePublicKey() throws Exception {
        try (InputStream in = CandidatePortalJobViewIntegrationTest.class.getClassLoader()
                .getResourceAsStream("keys/application_service_token_public_key.pem")) {
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
        }
    }

    @TestConfiguration
    static class TestJwtConfiguration {

        static final KeyPair KEY_PAIR = generateKeyPair();

        @Bean
        @Primary
        public PublicKey testJwtPublicKey() {
            return KEY_PAIR.getPublic();
        }

        private static KeyPair generateKeyPair() {
            try {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                return generator.generateKeyPair();
            } catch (Exception exception) {
                throw new IllegalStateException("Could not generate test RSA key pair", exception);
            }
        }
    }
}
