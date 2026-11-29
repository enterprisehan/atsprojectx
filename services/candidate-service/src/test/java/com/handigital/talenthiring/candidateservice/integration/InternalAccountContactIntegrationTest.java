package com.handigital.talenthiring.candidateservice.integration;

import com.handigital.talenthiring.candidateservice.client.DocumentServiceClient;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import com.handigital.talenthiring.candidateservice.security.JwtTestHelper;
import com.handigital.talenthiring.candidateservice.testsupport.InMemoryDocumentServiceClient;
import com.handigital.talenthiring.candidateservice.testsupport.TestDatabaseIsolation;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /internal/v1/candidates/{id}/account-contact (Candidate Lifecycle Step 4):
 * only an Application Service service token, for the candidate's own tenant,
 * gets candidateId + name + email — nothing else, and nobody else.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import(InternalAccountContactIntegrationTest.InMemoryDocumentServiceConfig.class)
@TestPropertySource(properties = {
        "spring.datasource.url=" + TestDatabaseIsolation.TEST_DATASOURCE_URL,
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class InternalAccountContactIntegrationTest {

    @TestConfiguration
    static class InMemoryDocumentServiceConfig {
        @Bean
        @Primary
        DocumentServiceClient inMemoryDocumentServiceClient() {
            return new InMemoryDocumentServiceClient();
        }
    }

    private static final String TENANT_A = "contact-tenant-a";
    private static final String TENANT_B = "contact-tenant-b";
    private static final String PATH = "/internal/v1/candidates/{id}/account-contact";
    private static final KeyPair APPLICATION_KEYS = rsa();
    private static final KeyPair FOREIGN_KEYS = rsa();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("application-service.service-token.public-key", () -> "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(APPLICATION_KEYS.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private CandidateRepository candidateRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Candidate candidate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DELETE FROM candidates");
        Candidate c = new Candidate();
        c.setTenantId(TENANT_A);
        c.setName("Asha Rao");
        c.setEmail("asha.rao@example.com");
        c.setMobile("9876543210");
        c.setClient("Acme");
        c.setCurrentCtc("12 LPA");
        c.setRemarks("internal recruiter remark");
        candidate = candidateRepository.save(c);
    }

    private static JwtBuilder claims(String tenantId, String scope) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("application-service").subject("application-service")
                .audience().add("candidate-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service").claim("scope", scope).claim("tenantId", tenantId)
                .claim("eventId", UUID.randomUUID().toString())
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(60)));
    }

    private static String sign(JwtBuilder builder, PrivateKey key) {
        return "Bearer " + builder.signWith(key, Jwts.SIG.RS256).compact();
    }

    private static String token(String tenantId) {
        return sign(claims(tenantId, "candidate.account-contact:read"), APPLICATION_KEYS.getPrivate());
    }

    @Test
    void applicationServiceToken_getsOnlyIdNameAndEmail(CapturedOutput output) throws Exception {
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization", token(TENANT_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", aMapWithSize(3)))
                .andExpect(jsonPath("$.candidateId").value(candidate.getId()))
                .andExpect(jsonPath("$.name").value("Asha Rao"))
                .andExpect(jsonPath("$.email").value("asha.rao@example.com"));
        assertFalse(output.getAll().contains("asha.rao@example.com"), "email logged");
    }

    @Test
    void otherTenant_andUnknownCandidate_areTheSame404() throws Exception {
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization", token(TENANT_B)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("CANDIDATE_NOT_FOUND"));
        mockMvc.perform(get(PATH, 999_999).header("Authorization", token(TENANT_A)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("CANDIDATE_NOT_FOUND"));
    }

    @Test
    void everythingButAnApplicationServiceToken_isRefused() throws Exception {
        Instant now = Instant.now();
        // no token
        mockMvc.perform(get(PATH, candidate.getId())).andExpect(status().isUnauthorized());
        // staff and candidate access JWTs (auth-service's key)
        mockMvc.perform(get(PATH, candidate.getId())
                        .header("Authorization", "Bearer " + JwtTestHelper.createManagementToken(TENANT_A, "boss")))
                .andExpect(status().isUnauthorized());
        // foreign key
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization",
                        sign(claims(TENANT_A, "candidate.account-contact:read"), FOREIGN_KEYS.getPrivate())))
                .andExpect(status().isUnauthorized());
        // wrong issuer, audience, type
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization",
                        sign(claims(TENANT_A, "candidate.account-contact:read").issuer("offer-service"),
                                APPLICATION_KEYS.getPrivate())))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization",
                        sign(Jwts.builder()
                                .issuer("application-service").subject("application-service")
                                .audience().add("auth-service").and()
                                .id(UUID.randomUUID().toString())
                                .claim("type", "service").claim("scope", "candidate.account-contact:read")
                                .claim("tenantId", TENANT_A)
                                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(60))),
                                APPLICATION_KEYS.getPrivate())))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization",
                        sign(claims(TENANT_A, "candidate.account-contact:read").claim("type", "access"),
                                APPLICATION_KEYS.getPrivate())))
                .andExpect(status().isUnauthorized());
        // expired, and an over-long lifetime
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization",
                        sign(claims(TENANT_A, "candidate.account-contact:read")
                                .issuedAt(Date.from(now.minusSeconds(600))).expiration(Date.from(now.minusSeconds(540))),
                                APPLICATION_KEYS.getPrivate())))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization",
                        sign(claims(TENANT_A, "candidate.account-contact:read")
                                .expiration(Date.from(now.plusSeconds(3600))), APPLICATION_KEYS.getPrivate())))
                .andExpect(status().isUnauthorized());
        // right key, wrong scope
        mockMvc.perform(get(PATH, candidate.getId()).header("Authorization",
                        sign(claims(TENANT_A, "candidate.view"), APPLICATION_KEYS.getPrivate())))
                .andExpect(status().isForbidden());
    }

    @Test
    void serviceTokenOpensNothingElse() throws Exception {
        // Other internal paths are denied; the public API never accepts a service token.
        mockMvc.perform(post(PATH, candidate.getId()).header("Authorization", token(TENANT_A)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/internal/v1/candidates/{id}", candidate.getId()).header("Authorization", token(TENANT_A)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/candidates/{id}", candidate.getId()).header("Authorization", token(TENANT_A)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/candidates/by-email").param("email", "asha.rao@example.com")
                        .header("Authorization", token(TENANT_A)))
                .andExpect(status().isUnauthorized());
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
