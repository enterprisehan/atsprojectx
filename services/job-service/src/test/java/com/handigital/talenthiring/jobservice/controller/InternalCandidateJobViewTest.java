package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.dto.CreateJobRequest;
import com.handigital.talenthiring.jobservice.dto.engagement.EngagementRequest;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.repository.JobApprovalHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobDistributionRepository;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.repository.JobStatusHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobVersionRepository;
import com.handigital.talenthiring.jobservice.security.TestJwtIssuer;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /internal/v1/jobs/{id}/candidate-view: only an Application Service
 * service token (aud job-service, scope job.candidate-view:read) gets the
 * candidate-safe view of a job in the token's own tenant. Staff and candidate
 * JWTs never authenticate here, and the view carries no internal field.
 */
@SpringBootTest
class InternalCandidateJobViewTest {

    private static final String TENANT = "tenant-internal-view";
    private static final String OTHER_TENANT = "tenant-internal-view-other";
    private static final String PATH = "/internal/v1/jobs/{jobId}/candidate-view";
    private static final String SCOPE = "job.candidate-view:read";
    private static final KeyPair APPLICATION_KEYS = rsa();
    private static final KeyPair FOREIGN_KEYS = rsa();

    /** Every key the candidate view may carry. */
    private static final Set<String> CANDIDATE_VIEW_KEYS = Set.of(
            "id", "title", "description", "responsibilities", "mustHave", "niceToHave", "employmentType",
            "workMode", "location", "minExperienceYears", "maxExperienceYears", "shiftTimings",
            "requiredSkills", "preferredSkills", "jdDocumentId",
            // V19: the candidate-safe freelancer engagement (null for other types)
            "engagement");

    /** Internal fields a candidate must never receive. */
    private static final Set<String> INTERNAL_KEYS = Set.of(
            "minSalary", "maxSalary", "currency", "hiringManagerUserId", "recruiters", "approvalNotes",
            "createdByUserId", "updatedByUserId", "status", "tenantId", "client", "department",
            "numberOfPositions", "noticePeriod", "contractDurationMonths", "jobDuration", "interviewRounds",
            "activatedAt", "closedAt", "createdAt", "updatedAt");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("application-service.service-token.public-key", () -> "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(APPLICATION_KEYS.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
    }

    private final JsonMapper objectMapper = new JsonMapper();

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private JobRepository jobRepository;
    @Autowired private JobRecruiterRepository jobRecruiterRepository;
    @Autowired private JobVersionRepository jobVersionRepository;
    @Autowired private JobApprovalHistoryRepository jobApprovalHistoryRepository;
    @Autowired private JobStatusHistoryRepository jobStatusHistoryRepository;
    @Autowired private JobDistributionRepository jobDistributionRepository;

    private MockMvc mockMvc;
    private String jobId;

    @BeforeEach
    void setUp() throws Exception {
        jobApprovalHistoryRepository.deleteAll();
        jobStatusHistoryRepository.deleteAll();
        jobDistributionRepository.deleteAll();
        jobRecruiterRepository.deleteAll();
        jobVersionRepository.deleteAll();
        jobRepository.deleteAll();
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        jobId = createJob(TENANT);
    }

    // ---------- tokens ----------

    private static String serviceToken(PrivateKey key, String audience, String scope, String tenant, Duration lifetime) {
        Instant now = Instant.now();
        return "Bearer " + Jwts.builder()
                .issuer("application-service")
                .subject("application-service")
                .audience().add(audience).and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service")
                .claim("scope", scope)
                .claim("tenantId", tenant)
                .claim("eventId", UUID.randomUUID().toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(lifetime)))
                .signWith(key, Jwts.SIG.RS256)
                .compact();
    }

    private static String serviceToken(String tenant) {
        return serviceToken(APPLICATION_KEYS.getPrivate(), "job-service", SCOPE, tenant, Duration.ofSeconds(60));
    }

    private static String adminToken(String tenant) {
        return TestJwtIssuer.accessToken(1, "admin-user", "MANAGEMENT", tenant,
                Set.of("job.manage", "candidate.view", "analytics.view", "candidate_portal.view"));
    }

    private static String candidateToken(String tenant) {
        return TestJwtIssuer.accessToken(900, "applicant", "CANDIDATE", tenant, Set.of("candidate_portal.view"));
    }

    private String createJob(String tenant) throws Exception {
        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build and maintain backend services");
        request.setResponsibilities("Own the job APIs");
        request.setMustHave("Java");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.HYBRID);
        request.setLocation("Chennai");
        request.setNumberOfPositions(3);
        request.setHiringManagerUserId(5);
        request.setClient("Confidential Client Ltd");
        request.setMinSalary(new BigDecimal("1200000"));
        request.setMaxSalary(new BigDecimal("1800000"));
        request.setCurrency("INR");
        request.setShiftTimings("General");
        request.setMinExperienceYears((short) 3);
        request.setMaxExperienceYears((short) 6);
        request.setRequiredSkills(List.of("Java", "Spring Boot"));
        var result = mockMvc.perform(post("/api/v1/jobs")
                        .cookie(new Cookie("auth_access", adminToken(tenant)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString();
    }

    // ---------- the service token ----------

    @Test
    void serviceToken_getsTheCandidateSafeView_withRequiredSkills_andNoInternals() throws Exception {
        var result = mockMvc.perform(get(PATH, jobId).header("Authorization", serviceToken(TENANT)))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.id").value(jobId))
                .andExpect(jsonPath("$.title").value("Backend Engineer"))
                .andExpect(jsonPath("$.location").value("Chennai"))
                .andExpect(jsonPath("$.workMode").value("HYBRID"))
                .andExpect(jsonPath("$.shiftTimings").value("General"))
                .andExpect(jsonPath("$.requiredSkills[0]").value("Java"))
                .andExpect(jsonPath("$.requiredSkills[1]").value("Spring Boot"))
                .andReturn();

        @SuppressWarnings("unchecked")
        Map<String, Object> body = objectMapper.readValue(result.getResponse().getContentAsString(), Map.class);
        assertThat(CANDIDATE_VIEW_KEYS).containsAll(body.keySet());
        assertThat(body.keySet()).doesNotContainAnyElementsOf(INTERNAL_KEYS);
    }

    @Test
    void serviceToken_isTenantScoped_andUnknownJobsAre404() throws Exception {
        String foreignJob = createJob(OTHER_TENANT);

        mockMvc.perform(get(PATH, foreignJob).header("Authorization", serviceToken(TENANT)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(PATH, UUID.randomUUID()).header("Authorization", serviceToken(TENANT)))
                .andExpect(status().isNotFound());
    }

    // ---------- the freelancer engagement (V19 / V20) ----------

    /** Every key a candidate may receive inside {@code engagement}. */
    private static final Set<String> ENGAGEMENT_KEYS = Set.of(
            "pricingModel", "engagementType", "availability", "expectedHoursPerWeek", "projectOverview",
            "projectScope", "deliverables", "acceptanceCriteria", "milestones", "expectedStartDate",
            "expectedEndDate", "engagementOngoing", "timezoneOverlap", "availabilityNotes");

    private String createFreelancerJob(List<EngagementRequest.Milestone> milestones) throws Exception {
        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Retail Image Annotator");
        request.setDescription("Annotate product images");
        request.setEmploymentType(EmploymentType.FREELANCER);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(2);
        request.setClient("Confidential Client Ltd");
        request.setMinSalary(new BigDecimal("151234"));
        request.setMaxSalary(new BigDecimal("276543"));
        request.setCurrency("GBP");
        request.setRequiredSkills(List.of("Labelling"));
        request.setEngagement(new EngagementRequest("MILESTONE", "ON_MILESTONE", "PROJECT_BASED",
                List.of("PART_TIME_AVAILABILITY"), null, "Label a retail image set", "40k product images",
                List.of("Labelled dataset", "QA report"), List.of("98% inter-annotator agreement"), milestones,
                LocalDate.of(2026, 12, 1), LocalDate.of(2027, 3, 31), false, "4h overlap with IST",
                "Weekdays only"));
        var result = mockMvc.perform(post("/api/v1/jobs")
                        .cookie(new Cookie("auth_access", adminToken(TENANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString();
    }

    private JsonNode candidateView(String id) throws Exception {
        String body = mockMvc.perform(get(PATH, id).header("Authorization", serviceToken(TENANT)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private static Set<String> keys(JsonNode node) {
        return Set.copyOf(node.propertyNames());
    }

    /**
     * The candidate view of a freelancer job carries the scope, deliverables,
     * acceptance criteria, timeline and the names of its options, and nothing
     * commercial or internal: no budget (figures, currency or unit), no payment
     * basis, no milestone amounts, percentages or payment conditions, and none
     * of the options' configuration (attributes, active flag).
     */
    @Test
    void freelancerEngagement_reachesTheCandidate_withoutCommercialTermsOrConfiguration() throws Exception {
        String byPercentage = createFreelancerJob(List.of(
                new EngagementRequest.Milestone("Pilot batch", LocalDate.of(2026, 12, 15), null,
                        new BigDecimal("37.50"), "Net 45 after pilot sign-off"),
                new EngagementRequest.Milestone("Full delivery", LocalDate.of(2027, 2, 28), null,
                        new BigDecimal("62.50"), "Paid within 10 days of acceptance")));
        String byAmount = createFreelancerJob(List.of(
                new EngagementRequest.Milestone("Pilot batch", LocalDate.of(2026, 12, 15),
                        new BigDecimal("98765.43"), null, "Invoice on pilot acceptance"),
                new EngagementRequest.Milestone("Full delivery", LocalDate.of(2027, 2, 28),
                        new BigDecimal("76543.21"), null, "Escrow release on final QA")));

        for (String id : List.of(byPercentage, byAmount)) {
            JsonNode view = candidateView(id);
            String serialised = view.toString();

            // Only candidate-safe keys, at every level.
            assertThat(CANDIDATE_VIEW_KEYS).containsAll(keys(view));
            assertThat(keys(view)).doesNotContainAnyElementsOf(INTERNAL_KEYS);
            JsonNode e = view.get("engagement");
            assertThat(ENGAGEMENT_KEYS).containsAll(keys(e));
            assertThat(keys(e.get("pricingModel"))).containsExactlyInAnyOrder("code", "label");
            assertThat(keys(e.get("engagementType"))).containsExactlyInAnyOrder("code", "label");
            for (JsonNode option : e.get("availability")) {
                assertThat(keys(option)).containsExactlyInAnyOrder("code", "label");
            }
            for (JsonNode milestone : e.get("milestones")) {
                assertThat(keys(milestone)).containsExactlyInAnyOrder("sequence", "description", "targetDate");
            }

            // Nothing commercial or configurational, by key or by value.
            for (String hidden : List.of(
                    // budget, currency and unit
                    "minSalary", "maxSalary", "151234", "276543", "GBP", "budgetUnit",
                    // payment basis
                    "paymentBasis", "ON_MILESTONE", "On milestone completion",
                    // milestone money and terms
                    "amount", "percentage", "37.5", "62.5", "98765.43", "76543.21", "paymentConditions",
                    "Net 45 after pilot sign-off", "Paid within 10 days of acceptance",
                    "Invoice on pilot acceptance", "Escrow release on final QA",
                    // option configuration
                    "attributes", "\"active\"", "requiresMilestones", "allowsMilestones", "requiresHoursPerWeek",
                    "rateCardBillingType", "allowedPricingModels", "systemDefault",
                    // other internals
                    "Confidential Client Ltd", "numberOfPositions", "tenantId", TENANT)) {
                assertThat(serialised).as("%s leaked into the candidate view", hidden).doesNotContain(hidden);
            }

            // What a candidate may see is all there.
            assertThat(view.get("employmentType").asString()).isEqualTo("FREELANCER");
            assertThat(e.get("pricingModel").get("code").asString()).isEqualTo("MILESTONE");
            assertThat(e.get("pricingModel").get("label").asString()).isNotBlank();
            assertThat(e.get("engagementType").get("code").asString()).isEqualTo("PROJECT_BASED");
            assertThat(e.get("availability").get(0).get("code").asString()).isEqualTo("PART_TIME_AVAILABILITY");
            assertThat(e.get("projectOverview").asString()).isEqualTo("Label a retail image set");
            assertThat(e.get("projectScope").asString()).isEqualTo("40k product images");
            assertThat(StreamSupport.stream(e.get("deliverables").spliterator(), false).map(JsonNode::asString))
                    .containsExactly("Labelled dataset", "QA report");
            assertThat(e.get("acceptanceCriteria").get(0).asString()).isEqualTo("98% inter-annotator agreement");
            assertThat(e.get("milestones").get(0).get("sequence").asInt()).isEqualTo(1);
            assertThat(e.get("milestones").get(0).get("description").asString()).isEqualTo("Pilot batch");
            assertThat(e.get("milestones").get(0).get("targetDate").asString()).isEqualTo("2026-12-15");
            assertThat(e.get("milestones").get(1).get("description").asString()).isEqualTo("Full delivery");
            assertThat(e.get("expectedStartDate").asString()).isEqualTo("2026-12-01");
            assertThat(e.get("expectedEndDate").asString()).isEqualTo("2027-03-31");
            assertThat(e.get("engagementOngoing").asBoolean()).isFalse();
            assertThat(e.get("timezoneOverlap").asString()).isEqualTo("4h overlap with IST");
            assertThat(e.get("availabilityNotes").asString()).isEqualTo("Weekdays only");
        }

        // Every other employment type carries no engagement at all.
        JsonNode fullTime = candidateView(jobId).get("engagement");
        assertThat(fullTime == null || fullTime.isNull()).isTrue();
    }

    // ---------- nobody else ----------

    @Test
    void userJwts_neverAuthenticateOnInternal() throws Exception {
        for (String token : new String[]{candidateToken(TENANT), adminToken(TENANT)}) {
            mockMvc.perform(get(PATH, jobId).header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(get(PATH, jobId).cookie(new Cookie("auth_access", token)))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(get(PATH, jobId)).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidServiceTokens_are401() throws Exception {
        PrivateKey own = APPLICATION_KEYS.getPrivate();
        for (String token : new String[]{
                serviceToken(FOREIGN_KEYS.getPrivate(), "job-service", SCOPE, TENANT, Duration.ofSeconds(60)),
                serviceToken(own, "candidate-service", SCOPE, TENANT, Duration.ofSeconds(60)),
                serviceToken(own, "job-service", SCOPE, TENANT, Duration.ofMinutes(30)),
                serviceToken(own, "job-service", SCOPE, TENANT, Duration.ofSeconds(-120)),
                serviceToken(own, "job-service", SCOPE, " ", Duration.ofSeconds(60))}) {
            mockMvc.perform(get(PATH, jobId).header("Authorization", token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void serviceTokenWithoutTheScope_is403_andEveryOtherInternalPathIsDenied() throws Exception {
        String otherScope = serviceToken(APPLICATION_KEYS.getPrivate(), "job-service",
                "candidate.account-contact:read", TENANT, Duration.ofSeconds(60));
        mockMvc.perform(get(PATH, jobId).header("Authorization", otherScope))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/internal/v1/jobs/{jobId}", jobId).header("Authorization", serviceToken(TENANT)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(PATH, jobId).header("Authorization", serviceToken(TENANT)))
                .andExpect(status().isForbidden());
    }

    @Test
    void serviceToken_neverAuthenticatesOnTheApi() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).header("Authorization", serviceToken(TENANT)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void staff_stillReadTheFullJobOnTheApi() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(new Cookie("auth_access", adminToken(TENANT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minSalary").value(1200000))
                .andExpect(jsonPath("$.client").value("Confidential Client Ltd"))
                .andExpect(jsonPath("$.requiredSkills[0]").value("Java"));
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
