package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.springframework.http.MediaType;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * /api/v1/applications/my-applications end to end (real DB, real signed JWTs,
 * full filter chain): the candidate is identified solely by the JWT's
 * candidateId claim and tenant, the endpoint is CANDIDATE-only, and nothing in
 * the request can redirect it to another candidate or tenant.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CandidatePortalIdentityIntegrationTest.TestJwtConfiguration.class)
class CandidatePortalIdentityIntegrationTest {

    private static final String TENANT_A = "portal-identity-a";
    private static final String TENANT_B = "portal-identity-b";
    private static final int OWN_CANDIDATE = 501;
    private static final int OTHER_CANDIDATE = 502;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationRepository applicationRepository;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    private final List<UUID> created = new ArrayList<>();
    private Application ownFirst;
    private Application ownSecond;
    private Application otherCandidates;
    private Application ownInOtherTenant;

    @BeforeEach
    void setUp() {
        ownFirst = save(OWN_CANDIDATE, TENANT_A);
        ownSecond = save(OWN_CANDIDATE, TENANT_A);
        otherCandidates = save(OTHER_CANDIDATE, TENANT_A);
        // Same candidate number in another tenant — must never surface.
        ownInOtherTenant = save(OWN_CANDIDATE, TENANT_B);
    }

    @AfterEach
    void tearDown() {
        applicationRepository.deleteAllById(created);
        created.clear();
    }

    private Application save(int candidateId, String tenantId) {
        Application application = new Application();
        application.setCandidateId(candidateId);
        application.setTenantId(tenantId);
        application.setJobId(UUID.randomUUID());
        application.setJobTitle("Job for " + candidateId);
        application.setSource("PORTAL_TEST");
        Application saved = applicationRepository.save(application);
        created.add(saved.getId());
        return saved;
    }

    // ------------------------------------------------------------ tokens

    private static JwtBuilder baseToken(String userType, String tenantId, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject("900")
                .claim("type", "access")
                .claim("username", "asha@example.com")
                .claim("userType", userType)
                .claim("tenantId", tenantId)
                .claim("permissions", permissions)
                .issuedAt(new Date(now))
                .expiration(new Date(now + 5 * 60 * 1000));
    }

    private static String sign(JwtBuilder builder) {
        return "Bearer " + builder.signWith(TestJwtConfiguration.KEY_PAIR.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static String candidateToken(Object candidateIdClaim, String tenantId) {
        JwtBuilder builder = baseToken("CANDIDATE", tenantId, List.of("candidate_portal.view"));
        if (candidateIdClaim != null) {
            builder.claim("candidateId", candidateIdClaim);
        }
        return sign(builder);
    }

    private static String ownToken() {
        return candidateToken(OWN_CANDIDATE, TENANT_A);
    }

    // ------------------------------------------------------- own access

    @Test
    void candidateSeesOnlyOwnApplicationsInOwnTenant() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications").header("Authorization", ownToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].id", containsInAnyOrder(
                        ownFirst.getId().toString(), ownSecond.getId().toString())))
                .andExpect(jsonPath("$.data[*].candidateId", containsInAnyOrder(OWN_CANDIDATE, OWN_CANDIDATE)));

        // No email -> candidate-service lookup any more.
        verifyNoInteractions(candidateServiceClient);
    }

    @Test
    void candidateReadsOwnSingleApplication() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", ownFirst.getId())
                        .header("Authorization", ownToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(ownFirst.getId().toString()));
    }

    @Test
    void candidateCannotReadAnotherCandidatesApplication() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", otherCandidates.getId())
                        .header("Authorization", ownToken()))
                .andExpect(status().isNotFound());
    }

    @Test
    void otherCandidateAndNonexistentApplicationLookIdentical() throws Exception {
        String other = mockMvc.perform(get("/api/v1/applications/my-applications/{id}", otherCandidates.getId())
                        .header("Authorization", ownToken()))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString()
                .replace(otherCandidates.getId().toString(), "ID").replaceAll("\"timestamp\":\"[^\"]*\"", "");
        UUID missingId = UUID.randomUUID();
        String missing = mockMvc.perform(get("/api/v1/applications/my-applications/{id}", missingId)
                        .header("Authorization", ownToken()))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString()
                .replace(missingId.toString(), "ID").replaceAll("\"timestamp\":\"[^\"]*\"", "");

        org.junit.jupiter.api.Assertions.assertEquals(other.replaceAll("\"path\":\"[^\"]*\"", ""),
                missing.replaceAll("\"path\":\"[^\"]*\"", ""));
    }

    // -------------------------------------------- request cannot override

    @Test
    void requestParametersCannotOverrideIdentity() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications")
                        .param("candidateId", String.valueOf(OTHER_CANDIDATE))
                        .param("email", "ravi@example.com")
                        .param("tenantId", TENANT_B)
                        .header("Authorization", ownToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].candidateId", containsInAnyOrder(OWN_CANDIDATE, OWN_CANDIDATE)));
    }

    @Test
    void tenantHeaderCannotOverrideTenant() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications")
                        .header("X-Tenant-ID", TENANT_B)
                        .header("Authorization", ownToken()))
                .andExpect(result -> {
                    int status = result.getResponse().getStatus();
                    String body = result.getResponse().getContentAsString();
                    // Either refused outright, or answered strictly from the JWT tenant.
                    org.junit.jupiter.api.Assertions.assertTrue(status == 403 || status == 200, "status " + status);
                    org.junit.jupiter.api.Assertions.assertFalse(body.contains(ownInOtherTenant.getId().toString()),
                            "tenant-B application leaked: " + body);
                });

        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", ownInOtherTenant.getId())
                        .header("X-Tenant-ID", TENANT_B)
                        .header("Authorization", ownToken()))
                .andExpect(result -> org.junit.jupiter.api.Assertions.assertTrue(
                        result.getResponse().getStatus() == 403 || result.getResponse().getStatus() == 404));
    }

    @Test
    void sameCandidateNumberInAnotherTenantIsNotVisible() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", ownInOtherTenant.getId())
                        .header("Authorization", ownToken()))
                .andExpect(status().isNotFound());
    }

    @Test
    void tenantBCandidateSeesOnlyTenantBApplications() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications")
                        .header("Authorization", candidateToken(OWN_CANDIDATE, TENANT_B)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].id").value(ownInOtherTenant.getId().toString()));
    }

    // ------------------------------------------------- missing / invalid

    @Test
    void candidateWithoutCandidateIdIsRefused() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications")
                        .header("Authorization", candidateToken(null, TENANT_A)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", ownFirst.getId())
                        .header("Authorization", candidateToken(null, TENANT_A)))
                .andExpect(status().isForbidden());
    }

    @Test
    void malformedCandidateIdClaimsAreRefused() throws Exception {
        for (Object claim : List.<Object>of("501", 0, -501, 501.5, List.of(501))) {
            mockMvc.perform(get("/api/v1/applications/my-applications")
                            .header("Authorization", candidateToken(claim, TENANT_A)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void nonexistentCandidateIdSeesNothing() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications")
                        .header("Authorization", candidateToken(999_999, TENANT_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", ownFirst.getId())
                        .header("Authorization", candidateToken(999_999, TENANT_A)))
                .andExpect(status().isNotFound());
    }

    // ----------------------------------------------------------- staff

    @Test
    void staffWithPortalPermissionCannotUseCandidatePortal() throws Exception {
        String recruiter = sign(baseToken("RECRUITER", TENANT_A,
                List.of("candidate.view", "candidate_portal.view")));

        mockMvc.perform(get("/api/v1/applications/my-applications").header("Authorization", recruiter))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", ownFirst.getId())
                        .header("Authorization", recruiter))
                .andExpect(status().isForbidden());
    }

    @Test
    void staffTokenCarryingCandidateIdIsStillRefused() throws Exception {
        String forged = sign(baseToken("SYSTEM_ADMIN", TENANT_A, List.of("candidate.view", "candidate_portal.view"))
                .claim("candidateId", OWN_CANDIDATE));

        mockMvc.perform(get("/api/v1/applications/my-applications").header("Authorization", forged))
                .andExpect(status().isForbidden());
    }

    @Test
    void staffWithOnlyCandidateViewIsRefused() throws Exception {
        String staff = sign(baseToken("RECRUITER", TENANT_A, List.of("candidate.view")));

        mockMvc.perform(get("/api/v1/applications/my-applications").header("Authorization", staff))
                .andExpect(status().isForbidden());
    }

    @Test
    void staffApplicationApisStillWork() throws Exception {
        String staff = sign(baseToken("RECRUITER", TENANT_A, List.of("candidate.view")));

        mockMvc.perform(get("/api/v1/applications/{id}", otherCandidates.getId()).header("Authorization", staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(otherCandidates.getId().toString()))
                .andExpect(jsonPath("$.data.status").value("SCREENING"));
    }

    @Test
    void candidateCannotUseStaffApplicationApis() throws Exception {
        mockMvc.perform(get("/api/v1/applications/{id}", ownFirst.getId()).header("Authorization", ownToken()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/applications/by-candidate/{c}", OTHER_CANDIDATE).header("Authorization", ownToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void candidatePortalProjectsCandidateFriendlyStatusInListAndDetail() throws Exception {
        // List endpoint returns candidate-facing status and statusLabel
        mockMvc.perform(get("/api/v1/applications/my-applications").header("Authorization", ownToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.data[0].statusLabel").value("Under Review"))
                .andExpect(jsonPath("$.data[0].rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.data[0].answers").doesNotExist())
                .andExpect(jsonPath("$.data[0].aiScreeningResult").doesNotExist());

        // Detail endpoint returns the exact same projection
        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", ownFirst.getId())
                        .header("Authorization", ownToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.data.statusLabel").value("Under Review"))
                .andExpect(jsonPath("$.data.rejectionReason").doesNotExist())
                .andExpect(jsonPath("$.data.answers").doesNotExist())
                .andExpect(jsonPath("$.data.aiScreeningResult").doesNotExist());
    }

    @Test
    void candidatePortalHidesInternalRejectionStatusAndDetails() throws Exception {
        Application rejectedApp = save(OWN_CANDIDATE, TENANT_A);
        rejectedApp.setStatus("L1_REJECTED");
        applicationRepository.save(rejectedApp);

        mockMvc.perform(get("/api/v1/applications/my-applications/{id}", rejectedApp.getId())
                        .header("Authorization", ownToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("NOT_SELECTED"))
                .andExpect(jsonPath("$.data.statusLabel").value("Not Selected"))
                .andExpect(jsonPath("$.data.rejectionReason").doesNotExist());
    }

    @Test
    void candidateCanConfirmOwnJd() throws Exception {
        ownFirst.setStatus("JD_SHARED");
        applicationRepository.save(ownFirst);

        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", ownFirst.getId())
                        .header("Authorization", ownToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agree\": true, \"comments\": \"Looks good\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JD_CONFIRMED"));

        Application updated = applicationRepository.findById(ownFirst.getId()).orElseThrow();
        assertEquals("JD_CONFIRMED", updated.getStatus());
    }

    @Test
    void candidateCannotConfirmAnotherCandidatesJd_returns404() throws Exception {
        otherCandidates.setStatus("JD_SHARED");
        applicationRepository.save(otherCandidates);

        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", otherCandidates.getId())
                        .header("Authorization", ownToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agree\": true}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void staffCannotUseCandidatePortalJdConfirmationEndpoint_returns403() throws Exception {
        ownFirst.setStatus("JD_SHARED");
        applicationRepository.save(ownFirst);

        String recruiter = sign(baseToken("RECRUITER", TENANT_A,
                List.of("candidate.view", "candidate_portal.view")));

        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", ownFirst.getId())
                        .header("Authorization", recruiter)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agree\": true}"))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------- unauthenticated

    @Test
    void unauthenticatedIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/applications/my-applications"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/applications/my-applications")
                        .header("Authorization", "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSignedByAnotherKeyIsRejected() throws Exception {
        KeyPair attacker = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        String token = "Bearer " + baseToken("CANDIDATE", TENANT_A, List.of("candidate_portal.view"))
                .claim("candidateId", OTHER_CANDIDATE)
                .signWith(attacker.getPrivate(), Jwts.SIG.RS256).compact();

        mockMvc.perform(get("/api/v1/applications/my-applications").header("Authorization", token))
                .andExpect(status().isUnauthorized());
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
