package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** What the panel-outcome tests share: Interview Service's generated key, its tokens, and the event body. */
abstract class InterviewPanelOutcomeTestSupport {

    static final KeyPair INTERVIEW_SERVICE_KEYS = generateRsa();
    static final KeyPair OFFER_SERVICE_KEYS = generateRsa();
    static final KeyPair UNTRUSTED_KEYS = generateRsa();

    static final String TENANT_A = "panel-tenant-a";
    static final String TENANT_B = "panel-tenant-b";
    static final int CANDIDATE_ID = 501;
    static final UUID JOB_ID = UUID.fromString("d9e8141a-2a93-4e3e-8a14-2a6c93055260");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ApplicationRepository applicationRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    static String path(UUID applicationId) {
        return "/internal/v1/applications/" + applicationId + "/interview-panel-outcome";
    }

    ResultActions postOutcome(UUID applicationId, String token, String json) throws Exception {
        var request = post(path(applicationId)).contentType(MediaType.APPLICATION_JSON).content(json);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    static String body(UUID eventId, UUID applicationId, String action) {
        return body(eventId, applicationId, CANDIDATE_ID, JOB_ID, action);
    }

    static String body(UUID eventId, UUID applicationId, int candidateId, UUID jobId, String action) {
        return "{\"eventId\":\"" + eventId + "\",\"eventType\":\"InterviewPanelCompleted\",\"eventVersion\":1,"
                + "\"interviewId\":\"" + UUID.randomUUID() + "\",\"applicationId\":\"" + applicationId + "\","
                + "\"candidateId\":" + candidateId + ",\"jobId\":\"" + jobId + "\",\"action\":\"" + action + "\","
                + "\"occurredAt\":\"2026-11-02T10:00:00+05:30\"}";
    }

    static Map<String, Object> claims(UUID applicationId, UUID eventId, String tenantId) {
        Instant now = Instant.now();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "interview-service");
        claims.put("aud", "application-service");
        claims.put("sub", "interview-service");
        claims.put("type", "service");
        claims.put("scope", "application.interview-panel-outcome:write");
        claims.put("tenantId", tenantId);
        claims.put("applicationId", applicationId.toString());
        claims.put("eventId", eventId.toString());
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("iat", Date.from(now));
        claims.put("exp", Date.from(now.plusSeconds(60)));
        return claims;
    }

    static String sign(Map<String, Object> claims, PrivateKey key) {
        return Jwts.builder().claims(claims).signWith(key, Jwts.SIG.RS256).compact();
    }

    static String token(UUID applicationId, UUID eventId) {
        return token(applicationId, eventId, TENANT_A);
    }

    static String token(UUID applicationId, UUID eventId, String tenantId) {
        return sign(claims(applicationId, eventId, tenantId), INTERVIEW_SERVICE_KEYS.getPrivate());
    }

    Application save(String tenantId, String status) {
        Application application = new Application();
        application.setTenantId(tenantId);
        application.setCandidateId(CANDIDATE_ID);
        application.setJobId(JOB_ID);
        application.setSource("portal");
        application.setStatus(status);
        return applicationRepository.save(application);
    }

    /** Another candidate's application: one tenant, candidate and job can have only one. */
    Application saveAnother(String tenantId, String status) {
        Application application = new Application();
        application.setTenantId(tenantId);
        application.setCandidateId((int) (Math.random() * 1_000_000) + 1000);
        application.setJobId(JOB_ID);
        application.setSource("portal");
        application.setStatus(status);
        return applicationRepository.save(application);
    }

    String statusOf(UUID applicationId) {
        return applicationRepository.findById(applicationId).orElseThrow().getStatus();
    }

    int historyRows(UUID applicationId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from application_status_history where application_id = ?", Integer.class, applicationId);
    }

    void cleanDatabase() {
        jdbcTemplate.update("delete from application_status_history");
        jdbcTemplate.update("delete from applications");
    }

    static String pem(KeyPair keys) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(keys.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    private static KeyPair generateRsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
