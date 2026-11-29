package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.ApplicationSummary;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateSummary;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.client.JobSummary;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.exception.ExternalResourceNotFoundException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceAccessDeniedException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceUnavailableException;
import com.handigital.talenthiring.offerservice.exception.ExternalTenantMismatchException;
import com.handigital.talenthiring.offerservice.exception.InvalidExternalResponseException;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full stack: real security filter chain + JWTs, real controller/service, real
 * Testcontainers PostgreSQL (TestDatabaseIsolation). Only the three
 * downstream clients are mocked — their HTTP behaviour (JWT forwarding,
 * tenant checks, status mapping) is pinned by the client tests and
 * OfferWorkflowDownstreamTest.
 */
@SpringBootTest(properties = "offer.offers.freelancer-requires-rate-card=false") // legacy Batch 2 rules; guard-on is OfferFreelancerGuardIntegrationTest
@AutoConfigureMockMvc
class OfferControllerIntegrationTest {

    private static final String BASE = "/api/v1/offers";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);

    private static final Set<String> MANAGER_PERMS = Set.of("offer.manage", "offer.view", "candidate.view");

    private static final int HR_ID = 20;
    private static final int RECRUITER_ID = 11;
    private static final int OTHER_RECRUITER_ID = 12;
    private static final int CANDIDATE_ID = 501;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    private final UUID applicationId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from offers");
    }

    // ================================================================ CREATE

    @Test
    void create_valid_returns201WithServerDerivedSnapshot() throws Exception {
        stubHappyPath("FULL_TIME");
        OffsetDateTime expiresAt = future();

        postOffer(hrToken(), body(applicationId, "2400000.50", "INR", "FULL_TIME", expiresAt))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.message").value("Offer created"))
                .andExpect(jsonPath("$.data.id").value(notNullValue()))
                .andExpect(jsonPath("$.data.applicationId").value(applicationId.toString()))
                .andExpect(jsonPath("$.data.candidateId").value(CANDIDATE_ID))
                .andExpect(jsonPath("$.data.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.data.candidateName").value("Asha Candidate"))
                .andExpect(jsonPath("$.data.jobTitle").value("Backend Engineer"))
                .andExpect(jsonPath("$.data.employmentType").value("FULL_TIME"))
                .andExpect(jsonPath("$.data.salary").value(2400000.50))
                .andExpect(jsonPath("$.data.currency").value("INR"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.creatorUserId").value(HR_ID))
                .andExpect(jsonPath("$.data.createdByName").value("hr.user"))
                .andExpect(jsonPath("$.data.withdrawnAt").value(nullValue()))
                .andExpect(jsonPath("$.data.createdAt").value(notNullValue()))
                .andExpect(jsonPath("$.data.publicTokenJti").doesNotExist())
                .andExpect(jsonPath("$.data.tenantId").doesNotExist());

        Map<String, Object> row = jdbcTemplate.queryForMap("select * from offers");
        assertEquals(TENANT_A, row.get("tenant_id"));
        assertEquals(new BigDecimal("2400000.50"), row.get("salary"));
        assertEquals("PENDING", row.get("status"));
        assertNull(row.get("public_token_jti"));
        assertTrue(expiresAt.toInstant().equals(((java.sql.Timestamp) row.get("expires_at")).toInstant()));
    }

    @Test
    void create_idsComeFromApplicationService_andEveryLookupUsesTheJwtTenant() throws Exception {
        stubHappyPath("FULL_TIME");

        postOffer(hrToken(), body(applicationId, "100.00", "INR", "FULL_TIME", future()))
                .andExpect(status().isCreated());

        verify(applicationServiceClient).getApplication(applicationId, TENANT_A);
        verify(candidateServiceClient).getCandidate(CANDIDATE_ID, TENANT_A);
        verify(jobServiceClient).getJob(jobId, TENANT_A);
    }

    @Test
    void create_clientCannotOverrideServerDerivedFields() throws Exception {
        stubHappyPath("FULL_TIME");
        String hostile = """
                {"applicationId":"%s","salary":100.00,"currency":"INR","employmentType":"FULL_TIME",
                 "expiresAt":"%s",
                 "candidateId":999,"jobId":"%s","tenantId":"%s","creatorUserId":777,
                 "createdByName":"Mallory","candidateName":"Someone Else","jobTitle":"CEO",
                 "status":"ACCEPTED","publicTokenJti":"forged","acceptedAt":"%s"}"""
                .formatted(applicationId, future(), UUID.randomUUID(), TENANT_B, future(), future());

        postOffer(hrToken(), hostile)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.candidateId").value(CANDIDATE_ID))
                .andExpect(jsonPath("$.data.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.data.creatorUserId").value(HR_ID))
                .andExpect(jsonPath("$.data.createdByName").value("hr.user"))
                .andExpect(jsonPath("$.data.candidateName").value("Asha Candidate"))
                .andExpect(jsonPath("$.data.jobTitle").value("Backend Engineer"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.acceptedAt").value(nullValue()));

        Map<String, Object> row = jdbcTemplate.queryForMap("select * from offers");
        assertEquals(TENANT_A, row.get("tenant_id"));
        assertEquals(CANDIDATE_ID, row.get("candidate_id"));
        assertEquals(jobId, row.get("job_id"));
        assertEquals(HR_ID, row.get("creator_user_id"));
        assertNull(row.get("public_token_jti"));
        verify(applicationServiceClient).getApplication(applicationId, TENANT_A);
    }

    @Test
    void create_missingApplicationId_is400() throws Exception {
        postOffer(hrToken(), """
                {"salary":100.00,"currency":"INR","employmentType":"FULL_TIME","expiresAt":"%s"}"""
                .formatted(future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details", contains("applicationId is required")));
        verifyNoInteractions(applicationServiceClient);
    }

    @Test
    void create_missingSalary_is400() throws Exception {
        postOffer(hrToken(), """
                {"applicationId":"%s","currency":"INR","employmentType":"FULL_TIME","expiresAt":"%s"}"""
                .formatted(applicationId, future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details", contains("salary is required")));
        verifyNoInteractions(applicationServiceClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1", "-0.01"})
    void create_zeroOrNegativeSalary_is400(String salary) throws Exception {
        postOffer(hrToken(), body(applicationId, salary, "INR", "FULL_TIME", future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details", contains("salary must be greater than zero")));
        verifyNoInteractions(applicationServiceClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"100.001", "99999999999999.00"})
    void create_salaryBeyondTwoDecimalsOrThirteenDigits_is400(String salary) throws Exception {
        postOffer(hrToken(), body(applicationId, salary, "INR", "FULL_TIME", future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        verifyNoInteractions(applicationServiceClient);
    }

    @Test
    void create_nonNumericSalary_is400() throws Exception {
        postOffer(hrToken(), body(applicationId, "\"lots\"", "INR", "FULL_TIME", future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("MALFORMED_REQUEST_BODY"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"inr", "RUPEE", "IN", "I1R", " "})
    void create_invalidCurrency_is400(String currency) throws Exception {
        postOffer(hrToken(), body(applicationId, "100.00", currency, "FULL_TIME", future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        verifyNoInteractions(applicationServiceClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"INR", "USD", "GBP", "EUR"})
    void create_frontendCurrencies_areAcceptedAsSent(String currency) throws Exception {
        stubHappyPath("FULL_TIME");

        postOffer(hrToken(), body(applicationId, "100.00", currency, "FULL_TIME", future()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.currency").value(currency));
    }

    @Test
    void create_pastExpiresAt_is400() throws Exception {
        postOffer(hrToken(), body(applicationId, "100.00", "INR", "FULL_TIME", OffsetDateTime.now(IST).minusMinutes(1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details", contains("expiresAt must be in the future")));
        verifyNoInteractions(applicationServiceClient);
    }

    @Test
    void create_missingExpiresAt_is400() throws Exception {
        postOffer(hrToken(), """
                {"applicationId":"%s","salary":100.00,"currency":"INR","employmentType":"FULL_TIME"}"""
                .formatted(applicationId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details", contains("expiresAt is required")));
    }

    @Test
    void create_expiresAtWithoutOffset_isRejected_noServerTimezoneAssumed() throws Exception {
        postOffer(hrToken(), """
                {"applicationId":"%s","salary":100.00,"currency":"INR","employmentType":"FULL_TIME",
                 "expiresAt":"2030-01-01T10:00:00"}""".formatted(applicationId))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(applicationServiceClient);
    }

    @Test
    void create_futureExpiresAt_isStoredAsTheSameInstant() throws Exception {
        stubHappyPath("FULL_TIME");
        OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.UTC).plusDays(3).truncatedTo(ChronoUnit.SECONDS);

        postOffer(hrToken(), body(applicationId, "100.00", "INR", "FULL_TIME", expiresAt))
                .andExpect(status().isCreated());

        OffsetDateTime stored = jdbcTemplate.queryForObject("select expires_at from offers", OffsetDateTime.class);
        assertTrue(expiresAt.isEqual(stored), () -> expiresAt + " vs " + stored);
    }

    @Test
    void create_applicationNotFound_is404() throws Exception {
        doThrow(new ExternalResourceNotFoundException("application-service", "Application", applicationId, null)).when(applicationServiceClient).getApplication(applicationId, TENANT_A);

        postOffer(hrToken(), validBody())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("Application " + applicationId + " was not found."));
        assertEquals(0, offerCount());
    }

    @Test
    void create_candidateNotFound_is404() throws Exception {
        stubApplication("SELECTED");
        doThrow(new ExternalResourceNotFoundException("candidate-service", "Candidate", CANDIDATE_ID, null)).when(candidateServiceClient).getCandidate(CANDIDATE_ID, TENANT_A);

        postOffer(hrToken(), validBody())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Candidate " + CANDIDATE_ID + " was not found."));
        assertEquals(0, offerCount());
    }

    @Test
    void create_jobNotFound_is404() throws Exception {
        stubApplication("SELECTED");
        stubCandidate();
        doThrow(new ExternalResourceNotFoundException("job-service", "Job", jobId, null)).when(jobServiceClient).getJob(jobId, TENANT_A);

        postOffer(hrToken(), validBody())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Job " + jobId + " was not found."));
        assertEquals(0, offerCount());
    }

    @Test
    void create_downstreamUnavailable_is503_withoutDetails() throws Exception {
        stubApplication("SELECTED");
        stubCandidate();
        doThrow(new ExternalServiceUnavailableException(
                "job-service", "job-service is unreachable at http://10.0.0.5:8082", null)).when(jobServiceClient).getJob(jobId, TENANT_A);

        postOffer(hrToken(), validBody())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("A dependent service could not be reached. Please try again shortly."));
        assertEquals(0, offerCount());
    }

    @Test
    void create_tenantMismatchFromAnyDownstream_is403_andNothingIsStored() throws Exception {
        doThrow(new ExternalTenantMismatchException("application-service", "Application", applicationId)).when(applicationServiceClient).getApplication(applicationId, TENANT_A);

        postOffer(hrToken(), validBody())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));

        stubApplication("SELECTED");
        doThrow(new ExternalTenantMismatchException("candidate-service", "Candidate", CANDIDATE_ID)).when(candidateServiceClient).getCandidate(CANDIDATE_ID, TENANT_A);
        postOffer(hrToken(), validBody()).andExpect(status().isForbidden());

        stubCandidate();
        doThrow(new ExternalTenantMismatchException("job-service", "Job", jobId)).when(jobServiceClient).getJob(jobId, TENANT_A);
        postOffer(hrToken(), validBody()).andExpect(status().isForbidden());

        assertEquals(0, offerCount());
    }

    @Test
    void create_downstreamErrorMappingIsPreserved() throws Exception {
        doThrow(new ExternalServiceAccessDeniedException("application-service", "403", null)).when(applicationServiceClient).getApplication(applicationId, TENANT_A);
        postOffer(hrToken(), validBody())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));

        doThrow(new InvalidExternalResponseException("application-service", "bad body", null)).when(applicationServiceClient).getApplication(applicationId, TENANT_A);
        postOffer(hrToken(), validBody())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    void create_initialStatusIsPending_andCreatorComesFromJwtSubject() throws Exception {
        stubHappyPath("FULL_TIME");
        String token = TestJwtIssuer.accessToken(4242, "someone", "HR_MANAGER", TENANT_A, MANAGER_PERMS);

        postOffer(token, validBody())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.creatorUserId").value(4242))
                .andExpect(jsonPath("$.data.createdByName").value("someone"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SCREENING", "L2_SELECTED", "HR_ROUND", "OFFER_ACCEPTED", "OFFER_DECLINED", "HOLD", "DROP"})
    void create_applicationNotAtOfferStage_is409(String applicationStatus) throws Exception {
        stubApplication(applicationStatus);

        postOffer(hrToken(), validBody())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_ELIGIBLE"));
        verifyNoInteractions(candidateServiceClient, jobServiceClient);
        assertEquals(0, offerCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECTED", "NEGOTIATION"})
    void create_applicationAtOfferStage_isAccepted(String applicationStatus) throws Exception {
        stubApplication(applicationStatus);
        stubCandidate();
        stubJob("FULL_TIME");

        postOffer(hrToken(), validBody()).andExpect(status().isCreated());
    }

    @Test
    void create_secondPendingOfferForSameApplication_is409() throws Exception {
        stubHappyPath("FULL_TIME");
        postOffer(hrToken(), validBody()).andExpect(status().isCreated());

        postOffer(hrToken(), validBody())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("DUPLICATE_OFFER"));
        assertEquals(1, offerCount());
    }

    @Test
    void create_afterWithdrawal_aNewOfferIsAllowed() throws Exception {
        stubHappyPath("FULL_TIME");
        String id = idOf(postOffer(hrToken(), validBody()).andExpect(status().isCreated()));
        withdraw(hrToken(), id).andExpect(status().isOk());

        postOffer(hrToken(), validBody()).andExpect(status().isCreated());
        assertEquals(2, offerCount());
    }

    @Test
    void create_concurrentDuplicates_onlyOneSucceeds() throws Exception {
        stubHappyPath("FULL_TIME");
        String token = hrToken();

        List<Integer> statuses = runConcurrently(6, () -> postOffer(token, validBody()).andReturn().getResponse().getStatus());

        assertEquals(1, statuses.stream().filter(s -> s == 201).count(), statuses::toString);
        assertEquals(5, statuses.stream().filter(s -> s == 409).count(), statuses::toString);
        assertEquals(1, offerCount());
    }

    // ============================================================ EMPLOYMENT

    @ParameterizedTest
    @EnumSource(value = EmploymentType.class, names = {"FULL_TIME", "PART_TIME", "CONTRACT", "INTERNSHIP", "TEMPORARY"})
    void create_jobEmploymentTypes_areTakenFromTheJob(EmploymentType type) throws Exception {
        stubHappyPath(type.name());

        postOffer(hrToken(), body(applicationId, "100.00", "INR", type.name(), future()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.employmentType").value(type.name()));
        assertEquals(type.name(), jdbcTemplate.queryForObject("select employment_type from offers", String.class));
    }

    @Test
    void create_freelancer_mayBeChosenWhateverTheJobType() throws Exception {
        stubHappyPath("CONTRACT");

        postOffer(hrToken(), body(applicationId, "1200000.00", "INR", "FREELANCER", future()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.employmentType").value("FREELANCER"));
    }

    @Test
    void create_guardOff_freelancerJobStillTakesAFreelancerOffer() throws Exception {
        // P0: FREELANCER is a job type; this class pins offer.offers.freelancer-requires-rate-card=false (legacy rules).
        stubHappyPath("FREELANCER");

        postOffer(hrToken(), body(applicationId, "1200000.00", "INR", "FREELANCER", future()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.employmentType").value("FREELANCER"));
    }

    @Test
    void create_guardOff_legacyTemporaryJobStillTakesAFreelancerOffer() throws Exception {
        // Requisitions saved as "Freelancer" before P0 are TEMPORARY; their hires keep this path (D4).
        stubHappyPath("TEMPORARY");

        postOffer(hrToken(), body(applicationId, "1200000.00", "INR", "FREELANCER", future()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.employmentType").value("FREELANCER"));
    }

    @Test
    void create_guardOff_payrollTypeOnAFreelancerJob_is400() throws Exception {
        stubHappyPath("FREELANCER");

        postOffer(hrToken(), body(applicationId, "100.00", "INR", "TEMPORARY", future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("EMPLOYMENT_TYPE_MISMATCH"));
        assertEquals(0, offerCount());
    }

    @Test
    void create_nonFreelancerTypeThatDiffersFromTheJob_is400() throws Exception {
        stubHappyPath("CONTRACT");

        postOffer(hrToken(), body(applicationId, "100.00", "INR", "FULL_TIME", future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("EMPLOYMENT_TYPE_MISMATCH"));
        assertEquals(0, offerCount());
    }

    @Test
    void create_consultantOfferForAConsultantJob_is201() throws Exception {
        // CONSULTANT joined the vocabulary in Batch 2 (decision A, V7).
        stubHappyPath("CONSULTANT");

        postOffer(hrToken(), body(applicationId, "150000.00", "INR", "CONSULTANT", future()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.employmentType").value("CONSULTANT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CONSULTANCY", "INTERN", "Full-time", "Freelancer", "full_time"})
    void create_unsupportedEmploymentType_is400(String type) throws Exception {
        postOffer(hrToken(), body(applicationId, "100.00", "INR", type, future()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));
        verifyNoInteractions(applicationServiceClient);
    }

    // ============================================================= RETRIEVAL

    @Test
    void get_existingOffer_returnsItWithoutSecurityFields() throws Exception {
        Offer offer = newOffer(TENANT_A, HR_ID);
        offer.setPublicTokenJti("secret-jti");
        Offer saved = offerRepository.save(offer);

        mockMvc.perform(get(BASE + "/" + saved.getId()).header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.id").value(saved.getId().toString()))
                .andExpect(jsonPath("$.data.candidateName").value("Asha Candidate"))
                .andExpect(jsonPath("$.data.publicTokenJti").doesNotExist())
                .andExpect(jsonPath("$.data.tenantId").doesNotExist());
    }

    @Test
    void get_missingOffer_is404() throws Exception {
        UUID missing = UUID.randomUUID();
        mockMvc.perform(get(BASE + "/" + missing).header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("OFFER_NOT_FOUND"));
    }

    @Test
    void get_otherTenantsOffer_is404() throws Exception {
        Offer tenantB = offerRepository.save(newOffer(TENANT_B, HR_ID));

        mockMvc.perform(get(BASE + "/" + tenantB.getId()).header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("OFFER_NOT_FOUND"));
    }

    @Test
    void get_nonTenantWideCaller_seesOnlyOffersTheyCreated() throws Exception {
        Offer own = offerRepository.save(newOffer(TENANT_A, RECRUITER_ID));
        Offer someoneElses = offerRepository.save(newOffer(TENANT_A, OTHER_RECRUITER_ID));

        mockMvc.perform(get(BASE + "/" + own.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/" + someoneElses.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isNotFound());
    }

    @Test
    void get_invalidId_is400() throws Exception {
        mockMvc.perform(get(BASE + "/not-a-uuid").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));
    }

    // ================================================================== LIST

    @Test
    void list_isTenantScoped_andTenantBCannotSeeTenantA() throws Exception {
        Offer a1 = offerRepository.save(newOffer(TENANT_A, HR_ID));
        Offer a2 = offerRepository.save(newOffer(TENANT_A, RECRUITER_ID));
        Offer b1 = offerRepository.save(newOffer(TENANT_B, HR_ID));

        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.items[*].id",
                        org.hamcrest.Matchers.containsInAnyOrder(a1.getId().toString(), a2.getId().toString())));

        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + tenantBHrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(b1.getId().toString()));
    }

    @Test
    void list_tenantQueryParameterIsIgnored() throws Exception {
        offerRepository.save(newOffer(TENANT_B, HR_ID));

        mockMvc.perform(get(BASE).param("tenantId", TENANT_B).header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void list_statusFilter() throws Exception {
        offerRepository.save(newOffer(TENANT_A, HR_ID));
        Offer withdrawn = newOffer(TENANT_A, HR_ID);
        withdrawn.setStatus(OfferStatus.WITHDRAWN);
        withdrawn.setWithdrawnAt(OffsetDateTime.now(IST));
        withdrawn = offerRepository.save(withdrawn);

        listAsHr("status", "WITHDRAWN")
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(withdrawn.getId().toString()));
    }

    @Test
    void list_unknownStatusFilter_is400() throws Exception {
        listAsHr("status", "EXPIRED")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));
    }

    @Test
    void list_applicationCandidateJobAndCreatorFilters() throws Exception {
        Offer target = newOffer(TENANT_A, RECRUITER_ID, UUID.randomUUID(), 777, UUID.randomUUID());
        target = offerRepository.save(target);
        offerRepository.save(newOffer(TENANT_A, HR_ID));
        offerRepository.save(newOffer(TENANT_B, RECRUITER_ID, target.getApplicationId(), 777, target.getJobId()));

        String id = target.getId().toString();
        listAsHr("applicationId", target.getApplicationId().toString())
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(id));
        listAsHr("candidateId", "777")
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(id));
        listAsHr("jobId", target.getJobId().toString())
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(id));
        listAsHr("creatorUserId", String.valueOf(RECRUITER_ID))
                .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(id));
    }

    @Test
    void list_nonTenantWideCaller_onlySeesOwnOffers() throws Exception {
        Offer own = offerRepository.save(newOffer(TENANT_A, RECRUITER_ID));
        offerRepository.save(newOffer(TENANT_A, OTHER_RECRUITER_ID));

        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(own.getId().toString()));
        mockMvc.perform(get(BASE).param("creatorUserId", String.valueOf(OTHER_RECRUITER_ID))
                        .header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void list_pagination() throws Exception {
        for (int i = 0; i < 5; i++) {
            offerRepository.save(newOffer(TENANT_A, HR_ID));
        }

        mockMvc.perform(get(BASE).param("page", "2").param("size", "2").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(2)))
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.pages").value(3));
        mockMvc.perform(get(BASE).param("page", "0").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE).param("size", "101").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void list_stableOrdering_newestFirstThenId() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ids.add(offerRepository.save(newOffer(TENANT_A, HR_ID)).getId());
        }
        OffsetDateTime older = OffsetDateTime.of(2026, 1, 1, 10, 0, 0, 0, IST);
        OffsetDateTime newer = older.plusDays(1);
        // Two pairs with identical createdAt: the tie must break on id ascending.
        jdbcTemplate.update("update offers set created_at = ? where id in (?, ?)", older, ids.get(0), ids.get(1));
        jdbcTemplate.update("update offers set created_at = ? where id in (?, ?)", newer, ids.get(2), ids.get(3));

        List<String> expected = new ArrayList<>();
        expected.addAll(sortedIds(ids.get(2), ids.get(3)));
        expected.addAll(sortedIds(ids.get(0), ids.get(1)));

        for (int run = 0; run < 2; run++) {
            mockMvc.perform(get(BASE).header("Authorization", "Bearer " + hrToken()))
                    .andExpect(jsonPath("$.data.items[*].id", contains(expected.toArray())));
        }
    }

    // ============================================================== WITHDRAW

    @Test
    void withdraw_pending_movesToWithdrawn_setsWithdrawnAtAndUpdatedAt() throws Exception {
        Offer saved = offerRepository.save(newOffer(TENANT_A, HR_ID));
        OffsetDateTime createdUpdatedAt = jdbcTemplate.queryForObject(
                "select updated_at from offers where id = ?", OffsetDateTime.class, saved.getId());

        withdraw(hrToken(), saved.getId().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Offer withdrawn"))
                .andExpect(jsonPath("$.data.status").value("WITHDRAWN"))
                .andExpect(jsonPath("$.data.withdrawnAt").value(notNullValue()));

        Map<String, Object> row = jdbcTemplate.queryForMap("select * from offers where id = ?", saved.getId());
        assertEquals("WITHDRAWN", row.get("status"));
        assertNotNull(row.get("withdrawn_at"));
        OffsetDateTime updatedAt = jdbcTemplate.queryForObject(
                "select updated_at from offers where id = ?", OffsetDateTime.class, saved.getId());
        assertTrue(updatedAt.isAfter(createdUpdatedAt));
        assertEquals(1, offerCount(), "withdrawal is a soft transition — the row stays");
    }

    @ParameterizedTest
    @EnumSource(value = OfferStatus.class, names = {"ACCEPTED", "DECLINED", "WITHDRAWN"})
    void withdraw_terminalStatus_is409_andRowIsUnchanged(OfferStatus status) throws Exception {
        Offer offer = newOffer(TENANT_A, HR_ID);
        offer.setStatus(status);
        Offer saved = offerRepository.save(offer);

        withdraw(hrToken(), saved.getId().toString())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_OFFER_TRANSITION"));

        assertEquals(status.name(), jdbcTemplate.queryForObject(
                "select status from offers where id = ?", String.class, saved.getId()));
    }

    @Test
    void withdraw_otherTenantsOffer_is404_andUnchanged() throws Exception {
        Offer tenantB = offerRepository.save(newOffer(TENANT_B, HR_ID));

        withdraw(hrToken(), tenantB.getId().toString())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("OFFER_NOT_FOUND"));
        assertEquals("PENDING", jdbcTemplate.queryForObject(
                "select status from offers where id = ?", String.class, tenantB.getId()));
    }

    @Test
    void withdraw_withoutOfferManage_is403() throws Exception {
        Offer saved = offerRepository.save(newOffer(TENANT_A, HR_ID));
        String viewer = TestJwtIssuer.accessToken(HR_ID, "viewer", "HR_MANAGER", TENANT_A, Set.of("offer.view"));

        withdraw(viewer, saved.getId().toString())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        assertEquals("PENDING", jdbcTemplate.queryForObject(
                "select status from offers where id = ?", String.class, saved.getId()));
    }

    @Test
    void withdraw_nonTenantWideCaller_cannotWithdrawSomeoneElsesOffer() throws Exception {
        Offer someoneElses = offerRepository.save(newOffer(TENANT_A, OTHER_RECRUITER_ID));
        Offer own = offerRepository.save(newOffer(TENANT_A, RECRUITER_ID, UUID.randomUUID(), CANDIDATE_ID, jobId));

        withdraw(recruiterToken(), someoneElses.getId().toString()).andExpect(status().isNotFound());
        withdraw(recruiterToken(), own.getId().toString()).andExpect(status().isOk());
    }

    @Test
    void withdraw_noStatusPatchEndpointExists() throws Exception {
        Offer saved = offerRepository.save(newOffer(TENANT_A, HR_ID));

        mockMvc.perform(patch(BASE + "/" + saved.getId() + "/status")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isNotFound());
        assertEquals("PENDING", jdbcTemplate.queryForObject(
                "select status from offers where id = ?", String.class, saved.getId()));
    }

    // ============================================================ CONCURRENCY

    @Test
    void withdraw_concurrentRequests_exactlyOneWins_stateNotCorrupted() throws Exception {
        Offer saved = offerRepository.save(newOffer(TENANT_A, HR_ID));
        String token = hrToken();
        String id = saved.getId().toString();

        List<Integer> statuses = runConcurrently(8, () -> withdraw(token, id).andReturn().getResponse().getStatus());

        assertEquals(1, statuses.stream().filter(s -> s == 200).count(), statuses::toString);
        assertEquals(7, statuses.stream().filter(s -> s == 409).count(), statuses::toString);
        Map<String, Object> row = jdbcTemplate.queryForMap("select status, withdrawn_at from offers where id = ?", saved.getId());
        assertEquals("WITHDRAWN", row.get("status"));
        assertNotNull(row.get("withdrawn_at"));
    }

    // =============================================================== SECURITY

    @Test
    void create_unauthenticated_is401() throws Exception {
        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
        verifyNoInteractions(applicationServiceClient);
    }

    @Test
    void create_withoutOfferManage_is403() throws Exception {
        String token = TestJwtIssuer.accessToken(HR_ID, "hr.user", "HR_MANAGER", TENANT_A,
                Set.of("offer.view", "candidate.view"));

        postOffer(token, validBody())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        verifyNoInteractions(applicationServiceClient);
    }

    @Test
    void create_roleNameAlone_grantsNothing() throws Exception {
        String admin = TestJwtIssuer.accessToken(1, "admin", "SYSTEM_ADMIN", TENANT_A, Set.of());

        postOffer(admin, validBody()).andExpect(status().isForbidden());
        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + admin)).andExpect(status().isForbidden());
    }

    @Test
    void create_withoutCandidateView_is403_becauseDownstreamLookupsNeedIt() throws Exception {
        String token = TestJwtIssuer.accessToken(HR_ID, "hr.user", "HR_MANAGER", TENANT_A, Set.of("offer.manage"));

        postOffer(token, validBody()).andExpect(status().isForbidden());
        verifyNoInteractions(applicationServiceClient);
    }

    @Test
    void create_withPermission_viaAccessCookie_succeeds() throws Exception {
        stubHappyPath("FULL_TIME");

        mockMvc.perform(post(BASE).cookie(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, hrToken()))
                        .contentType(MediaType.APPLICATION_JSON).content(validBody()))
                .andExpect(status().isCreated());
    }

    @Test
    void read_withOfferViewOnly_succeeds_butCannotCreate() throws Exception {
        Offer saved = offerRepository.save(newOffer(TENANT_A, HR_ID));
        String viewer = TestJwtIssuer.accessToken(HR_ID, "viewer", "HR_MANAGER", TENANT_A, Set.of("offer.view"));

        mockMvc.perform(get(BASE + "/" + saved.getId()).header("Authorization", "Bearer " + viewer))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + viewer))
                .andExpect(status().isOk());
        postOffer(viewer, validBody()).andExpect(status().isForbidden());
    }

    @Test
    void tenantIsAlwaysTakenFromJwt() throws Exception {
        stubHappyPath("FULL_TIME");
        doAnswer(invocation -> {
            assertEquals(TENANT_A, invocation.getArgument(1));
            return new ApplicationSummary(applicationId, TENANT_A, CANDIDATE_ID, jobId, "SELECTED");
        }).when(applicationServiceClient).getApplication(any(), anyString());

        mockMvc.perform(post(BASE).header("Authorization", "Bearer " + hrToken())
                        .header("X-Tenant-ID", TENANT_B)
                        .param("tenantId", TENANT_B)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody().replace("{", "{\"tenantId\":\"" + TENANT_B + "\",")))
                .andExpect(status().isCreated());

        assertEquals(TENANT_A, jdbcTemplate.queryForObject("select tenant_id from offers", String.class));
        verify(candidateServiceClient, never()).getCandidate(anyInt(), org.mockito.ArgumentMatchers.eq(TENANT_B));
    }

    // ================================================================ helpers

    private void stubHappyPath(String jobEmploymentType) {
        stubApplication("SELECTED");
        stubCandidate();
        stubJob(jobEmploymentType);
    }

    private void stubApplication(String applicationStatus) {
        doReturn(new ApplicationSummary(applicationId, TENANT_A, CANDIDATE_ID, jobId, applicationStatus)).when(applicationServiceClient).getApplication(applicationId, TENANT_A);
    }

    private void stubCandidate() {
        doReturn(new CandidateSummary(CANDIDATE_ID, TENANT_A, "Asha Candidate")).when(candidateServiceClient).getCandidate(CANDIDATE_ID, TENANT_A);
    }

    private void stubJob(String employmentType) {
        doReturn(new JobSummary(jobId, TENANT_A, "Backend Engineer", employmentType, "OPEN")).when(jobServiceClient).getJob(jobId, TENANT_A);
    }

    private static String hrToken() {
        return TestJwtIssuer.accessToken(HR_ID, "hr.user", "HR_MANAGER", TENANT_A, MANAGER_PERMS);
    }

    private static String tenantBHrToken() {
        return TestJwtIssuer.accessToken(HR_ID, "hr.b", "HR_MANAGER", TENANT_B, MANAGER_PERMS);
    }

    private static String recruiterToken() {
        return TestJwtIssuer.accessToken(RECRUITER_ID, "recruiter", "RECRUITER", TENANT_A, MANAGER_PERMS);
    }

    private static OffsetDateTime future() {
        return OffsetDateTime.now(IST).plusDays(7).truncatedTo(ChronoUnit.SECONDS);
    }

    private String validBody() {
        return body(applicationId, "2400000.00", "INR", "FULL_TIME", future());
    }

    private static String body(UUID applicationId, String salary, String currency, String employmentType,
                               OffsetDateTime expiresAt) {
        return """
                {"applicationId":"%s","salary":%s,"currency":"%s","employmentType":"%s","expiresAt":"%s"}"""
                .formatted(applicationId, salary, currency, employmentType, expiresAt);
    }

    private ResultActions postOffer(String token, String json) throws Exception {
        return mockMvc.perform(post(BASE).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions withdraw(String token, String offerId) throws Exception {
        return mockMvc.perform(patch(BASE + "/" + offerId + "/withdraw").header("Authorization", "Bearer " + token));
    }

    private ResultActions listAsHr(String param, String value) throws Exception {
        return mockMvc.perform(get(BASE).param(param, value).header("Authorization", "Bearer " + hrToken()));
    }

    private static String idOf(ResultActions result) throws Exception {
        return com.jayway.jsonpath.JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.data.id");
    }

    private Offer newOffer(String tenantId, int creatorUserId) {
        return newOffer(tenantId, creatorUserId, UUID.randomUUID(), CANDIDATE_ID, UUID.randomUUID());
    }

    private static Offer newOffer(String tenantId, int creatorUserId, UUID applicationId, int candidateId, UUID jobId) {
        Offer offer = new Offer(tenantId, applicationId, candidateId, jobId, creatorUserId, "hr.user",
                "Asha Candidate", "Backend Engineer", EmploymentType.FULL_TIME, new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(OffsetDateTime.now(IST).plusDays(7));
        return offer;
    }

    private int offerCount() {
        return jdbcTemplate.queryForObject("select count(*) from offers", Integer.class);
    }

    private static List<String> sortedIds(UUID first, UUID second) {
        // PostgreSQL orders uuid by its bytes, the same order as the canonical lower-case string.
        return java.util.stream.Stream.of(first.toString(), second.toString()).sorted().toList();
    }

    private static List<Integer> runConcurrently(int threads, Callable<Integer> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS));
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }
}
