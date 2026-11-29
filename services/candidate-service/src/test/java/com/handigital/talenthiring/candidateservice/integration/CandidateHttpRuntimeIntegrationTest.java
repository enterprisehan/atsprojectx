package com.handigital.talenthiring.candidateservice.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.candidateservice.dto.request.BulkCandidateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateCreateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateTransferRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateUpdateRequest;
import com.handigital.talenthiring.candidateservice.dto.response.CandidateResponse;
import com.handigital.talenthiring.candidateservice.client.DocumentServiceClient;
import com.handigital.talenthiring.candidateservice.security.JwtTestHelper;
import com.handigital.talenthiring.candidateservice.testsupport.InMemoryDocumentServiceClient;
import com.handigital.talenthiring.candidateservice.testsupport.TestDatabaseIsolation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/*
 * Real PostgreSQL + Flyway, but a throwaway Testcontainers database — never
 * the developer's candidate_db (see TestDatabaseIsolation). Document Service
 * is replaced by an in-memory fake so résumé round-trips never reach a
 * running document-service.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CandidateHttpRuntimeIntegrationTest.InMemoryDocumentServiceConfig.class)
@TestPropertySource(properties = {
        "spring.datasource.url=" + TestDatabaseIsolation.TEST_DATASOURCE_URL,
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
class CandidateHttpRuntimeIntegrationTest {

    @TestConfiguration
    static class InMemoryDocumentServiceConfig {
        @Bean
        @Primary
        DocumentServiceClient inMemoryDocumentServiceClient() {
            return new InMemoryDocumentServiceClient();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final String TENANT_A = "tenant-alpha";
    private static final String TENANT_B = "tenant-beta";

    private String mgmtTokenA;
    private String recruiterTokenA;
    private String employeeTokenA;
    private String mgmtTokenB;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("DELETE FROM candidates");
        jdbcTemplate.execute("DELETE FROM deletedcandidate");

        mgmtTokenA = JwtTestHelper.createManagementToken(TENANT_A, "managerA");
        recruiterTokenA = JwtTestHelper.createRecruiterToken(TENANT_A, "recruiterA");
        employeeTokenA = JwtTestHelper.createEmployeeToken(TENANT_A, "employeeA");
        mgmtTokenB = JwtTestHelper.createManagementToken(TENANT_B, "managerB");
    }

    private CandidateCreateRequest createBasicRequest(String name, String email, String mobile, String client) {
        CandidateCreateRequest req = new CandidateCreateRequest();
        req.setName(name);
        req.setEmail(email);
        req.setMobile(mobile);
        req.setClient(client);
        req.setPosition("Software Engineer");
        req.setProfile("Backend Developer");
        req.setCurrentCompany("Tech Corp");
        req.setExperience("5.0");
        req.setRecruiter("recruiterA");
        return req;
    }

    private CandidateResponse createCandidateViaHttp(String token, CandidateCreateRequest request) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/candidates")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode envelope = objectMapper.readTree(result.getResponse().getContentAsString());
        return objectMapper.treeToValue(envelope.get("data"), CandidateResponse.class);
    }

    // =========================================================================
    // 1. SECURITY & AUTHENTICATION FLOW
    // =========================================================================
    @Nested
    @DisplayName("1. Security & Authentication Flow")
    class SecurityFlowTests {

        @Test
        @DisplayName("Missing JWT returns 401")
        void requestWithoutJwt_returns401() throws Exception {
            mockMvc.perform(get("/api/v1/candidates"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Malformed JWT returns 401")
        void malformedJwt_returns401() throws Exception {
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer invalid.jwt.token"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Expired JWT returns 401")
        void expiredJwt_returns401() throws Exception {
            String expiredToken = JwtTestHelper.createExpiredToken(TENANT_A);
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer " + expiredToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Invalid signature JWT returns 401")
        void invalidSignatureJwt_returns401() throws Exception {
            String badSigToken = JwtTestHelper.createInvalidSignatureToken(TENANT_A);
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer " + badSigToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Refresh token used on access endpoint returns 401")
        void refreshTokenOnAccessEndpoint_returns401() throws Exception {
            String refreshToken = JwtTestHelper.createRefreshToken(TENANT_A);
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer " + refreshToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Missing tenantId in JWT returns 401")
        void missingTenantClaim_returns401() throws Exception {
            String missingTenantToken = JwtTestHelper.createMissingClaimToken("1", "user", "management", null);
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer " + missingTenantToken))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("JWT tenant is authoritative; missing X-Tenant-ID succeeds")
        void validJwtWithoutHeader_succeeds() throws Exception {
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("Matching X-Tenant-ID header succeeds")
        void matchingTenantHeader_succeeds() throws Exception {
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .header("X-Tenant-ID", TENANT_A))
                    .andExpect(status().isOk());
        }

        @Test
        @DisplayName("Conflicting X-Tenant-ID header returns 403 Forbidden")
        void conflictingTenantHeader_returns403() throws Exception {
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .header("X-Tenant-ID", TENANT_B))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"))
                    .andExpect(jsonPath("$.message").value("Tenant mismatch"));
        }

        @Test
        @DisplayName("Recruiter attempting DELETE returns 403 Forbidden (requires management)")
        void recruiterDelete_returns403() throws Exception {
            CandidateCreateRequest req = createBasicRequest("Recruiter Test", "rec.test@example.com", "9998887771", "ClientA");
            CandidateResponse c = createCandidateViaHttp(mgmtTokenA, req);

            mockMvc.perform(delete("/api/v1/candidates/" + c.getId())
                            .header("Authorization", "Bearer " + recruiterTokenA))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        }

        @Test
        @DisplayName("Employee without candidate.create attempting POST returns 403")
        void employeePostCandidate_returns403() throws Exception {
            CandidateCreateRequest req = createBasicRequest("Emp Test", "emp.test@example.com", "9998887772", "ClientA");

            mockMvc.perform(post("/api/v1/candidates")
                            .header("Authorization", "Bearer " + employeeTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("Employee without bulk.manage attempting POST /bulk returns 403")
        void employeeBulk_returns403() throws Exception {
            BulkCandidateRequest req = new BulkCandidateRequest();
            req.setAction("assign");
            req.setIds(List.of(1, 2));
            req.setValue("recruiterA");

            mockMvc.perform(post("/api/v1/candidates/bulk")
                            .header("Authorization", "Bearer " + employeeTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("Recruiter with candidate.edit attempting POST /transfer succeeds")
        void recruiterTransfer_succeeds() throws Exception {
            CandidateCreateRequest createReq = createBasicRequest("Transfer Test", "trans.test@example.com", "9998887779", "ClientA");
            createReq.setRecruiter("recruiter1");
            CandidateResponse created = createCandidateViaHttp(mgmtTokenA, createReq);

            CandidateTransferRequest req = new CandidateTransferRequest();
            req.setFromRecruiter("recruiter1");
            req.setToRecruiter("recruiter2");
            req.setIds(List.of(created.getId()));

            mockMvc.perform(post("/api/v1/candidates/transfer")
                            .header("Authorization", "Bearer " + recruiterTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.affected").value(1));
        }
    }

    // =========================================================================
    // 2. TENANT ISOLATION RUNTIME MATRIX
    // =========================================================================
    @Nested
    @DisplayName("2. Tenant Isolation Runtime Matrix")
    class TenantIsolationTests {

        @Test
        @DisplayName("Complete cross-tenant isolation across all endpoints")
        void crossTenantAccess_isCompletelyBlocked() throws Exception {
            // Create Candidate A in Tenant A
            CandidateCreateRequest reqA = createBasicRequest("Alice A", "alice@alpha.com", "9000000001", "Client Alpha");
            CandidateResponse cA = createCandidateViaHttp(mgmtTokenA, reqA);

            // Create Candidate B in Tenant B
            CandidateCreateRequest reqB = createBasicRequest("Bob B", "bob@beta.com", "9000000002", "Client Beta");
            CandidateResponse cB = createCandidateViaHttp(mgmtTokenB, reqB);

            // 1. Tenant A cannot GET Candidate B
            mockMvc.perform(get("/api/v1/candidates/" + cB.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("CANDIDATE_NOT_FOUND"));

            // 2. Tenant A cannot PUT Candidate B
            CandidateUpdateRequest updateReq = new CandidateUpdateRequest();
            updateReq.setName("Hacked Bob");
            mockMvc.perform(put("/api/v1/candidates/" + cB.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(updateReq)))
                    .andExpect(status().isNotFound());

            // 3. Tenant A cannot DELETE Candidate B
            mockMvc.perform(delete("/api/v1/candidates/" + cB.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isNotFound());

            // 4. Tenant A cannot GET Candidate B resume
            mockMvc.perform(get("/api/v1/candidates/" + cB.getId() + "/resume")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isNotFound());

            // 5. Tenant A list candidates sees ONLY Candidate A
            mockMvc.perform(get("/api/v1/candidates")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items", hasSize(1)))
                    .andExpect(jsonPath("$.data.items[0].email").value("alice@alpha.com"));

            // 6. Tenant A search for Bob returns empty
            mockMvc.perform(get("/api/v1/candidates/search")
                            .param("q", "Bob")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items", hasSize(0)))
                    .andExpect(jsonPath("$.data.total").value(0))
                    .andExpect(jsonPath("$.data.pages").value(0));

            // 7. Tenant A export contains only Candidate A
            MvcResult exportResult = mockMvc.perform(get("/api/v1/candidates/export")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-Total-Rows", "1"))
                    .andReturn();
            String csv = exportResult.getResponse().getContentAsString();
            assertThat(csv).contains("alice@alpha.com");
            assertThat(csv).doesNotContain("bob@beta.com");

            // 8. Tenant A recruiter listing does not show Tenant B candidates
            mockMvc.perform(get("/api/v1/candidates/by-recruiter/recruiterA")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(1)))
                    .andExpect(jsonPath("$.data[0].email").value("alice@alpha.com"));

            // 9. Tenant A cannot transfer Candidate B: the id is not one of recruiterA's
            //    candidates in tenant A, so it answers like any unowned id (404).
            CandidateTransferRequest transferReq = new CandidateTransferRequest();
            transferReq.setFromRecruiter("recruiterA");
            transferReq.setToRecruiter("recruiterNew");
            transferReq.setIds(List.of(cB.getId()));

            mockMvc.perform(post("/api/v1/candidates/transfer")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(transferReq)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NO_CANDIDATES_TO_TRANSFER"));

            // 10. Tenant A bulk cannot modify Candidate B
            BulkCandidateRequest bulkReq = new BulkCandidateRequest();
            bulkReq.setAction("assign");
            bulkReq.setIds(List.of(cB.getId()));
            bulkReq.setValue("recruiterA");

            mockMvc.perform(post("/api/v1/candidates/bulk")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(bulkReq)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.affected").value(0));
        }
    }

    // =========================================================================
    // 3. CRUD RUNTIME VERIFICATION
    // =========================================================================
    @Nested
    @DisplayName("3. CRUD Runtime Verification")
    class CrudTests {

        @Test
        @DisplayName("Create, Read, Update, Delete lifecycle in PostgreSQL")
        void fullCrudLifecycle_persistsAndCleansUp() throws Exception {
            // CREATE
            CandidateCreateRequest req = createBasicRequest("Carol C", "carol@alpha.com", "9111111111", "AlphaCorp");
            req.setCurrentCtc("12 LPA");
            req.setExpectedCtc("18 LPA");
            req.setSkills("Java, Spring Boot, PostgreSQL");

            CandidateResponse created = createCandidateViaHttp(mgmtTokenA, req);
            assertThat(created.getId()).isNotNull();
            assertThat(created.getEmail()).isEqualTo("carol@alpha.com");
            assertThat(created.getTenantId()).isEqualTo(TENANT_A);

            // READ
            mockMvc.perform(get("/api/v1/candidates/" + created.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.name").value("Carol C"))
                    .andExpect(jsonPath("$.data.currentCtc").value("12 LPA"))
                    .andExpect(jsonPath("$.data.skills").value("Java, Spring Boot, PostgreSQL"));

            // UPDATE
            CandidateUpdateRequest updateReq = new CandidateUpdateRequest();
            updateReq.setPosition("Lead Architect");
            updateReq.setExpectedCtc("22 LPA");

            mockMvc.perform(put("/api/v1/candidates/" + created.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(updateReq)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.position").value("Lead Architect"))
                    .andExpect(jsonPath("$.data.expectedCtc").value("22 LPA"));

            // Verify in PostgreSQL DB
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM candidates WHERE id = ? AND position = 'Lead Architect'",
                    Integer.class,
                    created.getId()
            );
            assertThat(count).isEqualTo(1);

            // DELETE
            mockMvc.perform(delete("/api/v1/candidates/" + created.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isNoContent());

            // GET after delete -> 404
            mockMvc.perform(get("/api/v1/candidates/" + created.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isNotFound());

            // Verify candidate deleted from candidates table
            Integer activeCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM candidates WHERE id = ?",
                    Integer.class,
                    created.getId()
            );
            assertThat(activeCount).isZero();

            // Verify candidate archived into deletedcandidate table
            Integer deletedCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM deletedcandidate WHERE candidate_email = ? AND tenant_id = ?",
                    Integer.class,
                    "carol@alpha.com",
                    TENANT_A
            );
            assertThat(deletedCount).isEqualTo(1);
        }
    }

    // =========================================================================
    // 4. DEDUPLICATION RUNTIME VERIFICATION
    // =========================================================================
    @Nested
    @DisplayName("4. Deduplication Runtime Verification")
    class DeduplicationTests {

        @Test
        @DisplayName("Case-insensitive, trimmed email dedup, cross-tenant allowed, reuse allowed")
        void deduplication_rulesEnforced() throws Exception {
            CandidateCreateRequest req1 = createBasicRequest("David Original", "david@domain.com", "9222222221", "ClientD");
            createCandidateViaHttp(mgmtTokenA, req1);

            // 1. Same tenant, uppercase email -> 400
            CandidateCreateRequest reqUpper = createBasicRequest("David Upper", "DAVID@DOMAIN.COM", "9222222222", "ClientD");
            mockMvc.perform(post("/api/v1/candidates")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(reqUpper)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"))
                    .andExpect(jsonPath("$.message").value("Candidate already exists with email: david@domain.com"));

            // 2. Same tenant, whitespace padded -> 400
            CandidateCreateRequest reqSpaced = createBasicRequest("David Spaced", "   david@domain.com   ", "9222222223", "ClientD");
            mockMvc.perform(post("/api/v1/candidates")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(reqSpaced)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Candidate already exists with email: david@domain.com"));

            // 3. Different tenant, same email -> 200 OK
            CandidateCreateRequest reqTenantB = createBasicRequest("David Tenant B", "david@domain.com", "9222222224", "ClientD");
            createCandidateViaHttp(mgmtTokenB, reqTenantB);

            // 4. Delete candidate in Tenant A, then reuse email -> 200 OK
            Integer davidAId = jdbcTemplate.queryForObject(
                    "SELECT id FROM candidates WHERE tenant_id = ? AND email = 'david@domain.com'",
                    Integer.class,
                    TENANT_A
            );
            mockMvc.perform(delete("/api/v1/candidates/" + davidAId)
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isNoContent());

            CandidateCreateRequest reqRecreated = createBasicRequest("David Recreated", "david@domain.com", "9222222225", "ClientD");
            CandidateResponse recreated = createCandidateViaHttp(mgmtTokenA, reqRecreated);
            assertThat(recreated.getId()).isNotNull();
            assertThat(recreated.getEmail()).isEqualTo("david@domain.com");
        }
    }

    // =========================================================================
    // 5. RESUME RUNTIME VERIFICATION
    // =========================================================================
    @Nested
    @DisplayName("5. Resume Runtime Verification")
    class ResumeTests {

        @Test
        @DisplayName("Upload PDF, sniff MIME, download, replace with DOCX, delete atomic cleanup")
        void resumeLifecycle_sniffingAndReplacement() throws Exception {
            byte[] pdfBytes = "%PDF-1.4\n%Test PDF Resume Content".getBytes(StandardCharsets.UTF_8);
            String pdfBase64 = Base64.getEncoder().encodeToString(pdfBytes);

            CandidateCreateRequest req = createBasicRequest("Eva Resume", "eva@alpha.com", "9333333331", "ClientE");
            req.setResume(pdfBase64);

            CandidateResponse created = createCandidateViaHttp(mgmtTokenA, req);
            assertThat(created.getResumePresent()).isTrue();

            // Download PDF
            MvcResult pdfDownload = mockMvc.perform(get("/api/v1/candidates/" + created.getId() + "/resume")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "application/pdf"))
                    .andExpect(header().string("Content-Disposition", containsString("_resume.pdf")))
                    .andReturn();

            assertThat(pdfDownload.getResponse().getContentAsByteArray()).isEqualTo(pdfBytes);

            // Replace with DOCX
            byte[] docxBytes = createMockDocxBytes();
            String docxBase64 = Base64.getEncoder().encodeToString(docxBytes);

            CandidateUpdateRequest updateReq = new CandidateUpdateRequest();
            updateReq.setResume(docxBase64);

            mockMvc.perform(put("/api/v1/candidates/" + created.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(updateReq)))
                    .andExpect(status().isOk());

            // Download replaced DOCX
            MvcResult docxDownload = mockMvc.perform(get("/api/v1/candidates/" + created.getId() + "/resume")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                    .andExpect(header().string("Content-Disposition", containsString("_resume.docx")))
                    .andReturn();

            assertThat(docxDownload.getResponse().getContentAsByteArray()).isEqualTo(docxBytes);

            // Delete candidate with resume - verify atomic cleanup from DB
            mockMvc.perform(delete("/api/v1/candidates/" + created.getId())
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isNoContent());

            Integer rowCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM candidates WHERE id = ?",
                    Integer.class,
                    created.getId()
            );
            assertThat(rowCount).isZero();
        }

        private byte[] createMockDocxBytes() throws Exception {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (ZipOutputStream zos = new ZipOutputStream(baos)) {
                zos.putNextEntry(new ZipEntry("[Content_Types].xml"));
                zos.write("<Types><Override PartName=\"/word/document.xml\"/></Types>".getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
                zos.putNextEntry(new ZipEntry("word/document.xml"));
                zos.write("<document>Mock DOCX Resume Content</document>".getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            return baos.toByteArray();
        }
    }

    // =========================================================================
    // 6. SEARCH & EXPORT RUNTIME VERIFICATION
    // =========================================================================
    @Nested
    @DisplayName("6. Search & Export Runtime Verification")
    class SearchAndExportTests {

        @Test
        @DisplayName("Search with pagination, filtering, and CSV export")
        void searchAndExport_functionalVerification() throws Exception {
            CandidateCreateRequest req1 = createBasicRequest("Frank Smith", "frank@alpha.com", "9444444441", "AlphaCorp");
            req1.setExperience("4.0");
            req1.setRecruiter("recruiter1");
            createCandidateViaHttp(mgmtTokenA, req1);

            CandidateCreateRequest req2 = createBasicRequest("Grace Hopper", "grace@alpha.com", "9444444442", "BetaCorp");
            req2.setExperience("8.5");
            req2.setRecruiter("recruiter2");
            createCandidateViaHttp(mgmtTokenA, req2);

            // Search by text "Grace"
            mockMvc.perform(get("/api/v1/candidates/search")
                            .param("q", "Grace")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items", hasSize(1)))
                    .andExpect(jsonPath("$.data.items[0].name").value("Grace Hopper"));

            // Search by recruiter
            mockMvc.perform(get("/api/v1/candidates/search")
                            .param("recruiter", "recruiter1")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items", hasSize(1)))
                    .andExpect(jsonPath("$.data.items[0].email").value("frank@alpha.com"));

            // Search by experience range (5 to 10)
            mockMvc.perform(get("/api/v1/candidates/search")
                            .param("experienceMin", "5.0")
                            .param("experienceMax", "10.0")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.items", hasSize(1)))
                    .andExpect(jsonPath("$.data.items[0].name").value("Grace Hopper"));

            // Export CSV
            MvcResult exportResult = mockMvc.perform(get("/api/v1/candidates/export")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
                    .andExpect(header().string("Content-Disposition", "attachment; filename=\"candidates.csv\""))
                    .andExpect(header().string("X-Total-Rows", "2"))
                    .andReturn();

            String csv = exportResult.getResponse().getContentAsString();
            assertThat(csv).startsWith("ID,Name,Email,Mobile,Experience (yrs),Client,Position,Recruiter,Date Created");
            assertThat(csv).contains("Frank Smith");
            assertThat(csv).contains("Grace Hopper");
            // Verify Application domain fields are NOT present
            assertThat(csv).doesNotContain("application_status");
            assertThat(csv).doesNotContain("job_id");
            assertThat(csv).doesNotContain("pipeline");
        }
    }

    // =========================================================================
    // 7. RECRUITER TRANSFER & BULK OPERATIONS
    // =========================================================================
    @Nested
    @DisplayName("7. Recruiter Transfer & Bulk Operations")
    class TransferAndBulkTests {

        @Test
        @DisplayName("Transfer recruiters and bulk update candidates")
        void transferAndBulk_executeCorrectly() throws Exception {
            CandidateCreateRequest req = createBasicRequest("Harry Transfer", "harry@alpha.com", "9555555551", "OldClient");
            req.setRecruiter("recruiterOld");
            CandidateResponse c = createCandidateViaHttp(mgmtTokenA, req);

            // Transfer recruiter
            CandidateTransferRequest transferReq = new CandidateTransferRequest();
            transferReq.setFromRecruiter("recruiterOld");
            transferReq.setToRecruiter("recruiterNew");
            transferReq.setIds(List.of(c.getId()));

            mockMvc.perform(post("/api/v1/candidates/transfer")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(transferReq)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message").value("Transferred 1 candidate(s) from recruiterOld to recruiterNew"))
                    .andExpect(jsonPath("$.data.affected").value(1));

            // Verify recruiter in DB
            String updatedRecruiter = jdbcTemplate.queryForObject(
                    "SELECT recruiter FROM candidates WHERE id = ?",
                    String.class,
                    c.getId()
            );
            assertThat(updatedRecruiter).isEqualTo("recruiterNew");

            // Bulk assign recruiter
            BulkCandidateRequest bulkReq = new BulkCandidateRequest();
            bulkReq.setAction("assign");
            bulkReq.setIds(List.of(c.getId()));
            bulkReq.setValue("recruiterBulkAssigned");

            mockMvc.perform(post("/api/v1/candidates/bulk")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(bulkReq)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message").value("1 candidate(s) updated"))
                    .andExpect(jsonPath("$.data.affected").value(1));

            // Verify recruiter in DB
            String bulkRecruiter = jdbcTemplate.queryForObject(
                    "SELECT recruiter FROM candidates WHERE id = ?",
                    String.class,
                    c.getId()
            );
            assertThat(bulkRecruiter).isEqualTo("recruiterBulkAssigned");
        }

        @Test
        @DisplayName("Transfer with null ids moves every candidate of the source recruiter")
        void transfer_nullIds_movesAll() throws Exception {
            int first = candidateOf("recruiterOld", "ivy@alpha.com", "9555555552");
            int second = candidateOf("recruiterOld", "jay@alpha.com", "9555555553");

            transfer("recruiterOld", "recruiterNew", null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message").value("Transferred 2 candidate(s) from recruiterOld to recruiterNew"))
                    .andExpect(jsonPath("$.data.affected").value(2));

            assertThat(recruiterOf(first)).isEqualTo("recruiterNew");
            assertThat(recruiterOf(second)).isEqualTo("recruiterNew");
        }

        @Test
        @DisplayName("Transfer with an empty ids list moves nothing")
        void transfer_emptyIds_movesNothing() throws Exception {
            int id = candidateOf("recruiterOld", "kim@alpha.com", "9555555554");

            transfer("recruiterOld", "recruiterNew", List.of())
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message").value("Transferred 0 candidate(s) from recruiterOld to recruiterNew"))
                    .andExpect(jsonPath("$.data.affected").value(0));

            assertThat(recruiterOf(id)).isEqualTo("recruiterOld");
        }

        @Test
        @DisplayName("Transfer from a recruiter with no candidates is 404")
        void transfer_sourceHasNoCandidates_is404() throws Exception {
            transfer("nobody", "recruiterNew", null)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NO_CANDIDATES_TO_TRANSFER"))
                    .andExpect(jsonPath("$.message").value("No candidates found for recruiter: nobody"));
        }

        @Test
        @DisplayName("Transfer of ids none of which belong to the source recruiter is 404 and changes nothing")
        void transfer_idsNotOwnedBySource_is404() throws Exception {
            candidateOf("recruiterOld", "lee@alpha.com", "9555555555");
            int someoneElses = candidateOf("recruiterOther", "max@alpha.com", "9555555556");

            transfer("recruiterOld", "recruiterNew", List.of(someoneElses, 987654))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NO_CANDIDATES_TO_TRANSFER"))
                    .andExpect(jsonPath("$.message")
                            .value("None of the selected candidates belong to recruiter: recruiterOld"));

            assertThat(recruiterOf(someoneElses)).isEqualTo("recruiterOther");
        }

        @Test
        @DisplayName("Transfer to the same recruiter stays a 400")
        void transfer_sameRecruiter_is400() throws Exception {
            int id = candidateOf("recruiterOld", "ned@alpha.com", "9555555557");

            transfer("recruiterOld", "recruiterOld", null)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));

            assertThat(recruiterOf(id)).isEqualTo("recruiterOld");
        }

        private int candidateOf(String recruiter, String email, String mobile) throws Exception {
            CandidateCreateRequest req = createBasicRequest("Transfer " + email, email, mobile, "Client");
            req.setRecruiter(recruiter);
            return createCandidateViaHttp(mgmtTokenA, req).getId();
        }

        private org.springframework.test.web.servlet.ResultActions transfer(
                String from, String to, List<Integer> ids) throws Exception {
            CandidateTransferRequest req = new CandidateTransferRequest();
            req.setFromRecruiter(from);
            req.setToRecruiter(to);
            req.setIds(ids);
            return mockMvc.perform(post("/api/v1/candidates/transfer")
                    .header("Authorization", "Bearer " + mgmtTokenA)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(req)));
        }

        private String recruiterOf(int candidateId) {
            return jdbcTemplate.queryForObject(
                    "SELECT recruiter FROM candidates WHERE id = ?", String.class, candidateId);
        }
    }

    // =========================================================================
    // 8. ERROR HANDLING RUNTIME VERIFICATION
    // =========================================================================
    @Nested
    @DisplayName("8. Error Handling Runtime Verification")
    class ErrorHandlingTests {

        @Test
        @DisplayName("Validation failure on required fields returns 400 with details")
        void validationFailure_returns400() throws Exception {
            CandidateCreateRequest emptyReq = new CandidateCreateRequest();

            mockMvc.perform(post("/api/v1/candidates")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(emptyReq)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.details").isArray());
        }

        @Test
        @DisplayName("Invalid email format returns 400")
        void invalidEmail_returns400() throws Exception {
            CandidateCreateRequest badEmailReq = createBasicRequest("Bad Email", "not-an-email", "9666666661", "ClientX");

            mockMvc.perform(post("/api/v1/candidates")
                            .header("Authorization", "Bearer " + mgmtTokenA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(badEmailReq)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        }

        @Test
        @DisplayName("Type mismatch in path variable returns 400")
        void pathTypeMismatch_returns400() throws Exception {
            mockMvc.perform(get("/api/v1/candidates/notanumber")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"))
                    .andExpect(jsonPath("$.message").value("Invalid value for parameter 'candidateId'"));
        }

        @Test
        @DisplayName("Candidate not found returns 404")
        void candidateNotFound_returns404() throws Exception {
            mockMvc.perform(get("/api/v1/candidates/999999")
                            .header("Authorization", "Bearer " + mgmtTokenA))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("CANDIDATE_NOT_FOUND"))
                    .andExpect(jsonPath("$.message").value("Candidate not found: 999999"));
        }
    }
}
