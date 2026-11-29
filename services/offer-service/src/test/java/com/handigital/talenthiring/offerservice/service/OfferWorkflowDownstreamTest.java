package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClientImpl;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClientImpl;
import com.handigital.talenthiring.offerservice.client.JobServiceClientImpl;
import com.handigital.talenthiring.offerservice.dto.CreateOfferRequest;
import com.handigital.talenthiring.offerservice.dto.OfferResponse;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceUnavailableException;
import com.handigital.talenthiring.offerservice.mapper.OfferMapper;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import com.handigital.talenthiring.offerservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.offerservice.security.JwtAuthenticationFilter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * The real create workflow over the real Phase 3 clients, with every
 * downstream answered by MockRestServiceServer (nothing leaves the JVM) and
 * the offer stored in the Testcontainers database.
 */
@SpringBootTest
class OfferWorkflowDownstreamTest {

    private static final String TENANT = "tenant-a";
    private static final String CALLER_JWT = "caller-access-jwt";
    private static final String APP_URL = "http://application-service.test";
    private static final String CANDIDATE_URL = "http://candidate-service.test";
    private static final String JOB_URL = "http://job-service.test";

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private OfferMapper offerMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private ConfigurableEnvironment environment;

    private MockRestServiceServer applicationServer;
    private MockRestServiceServer candidateServer;
    private MockRestServiceServer jobServer;
    private OfferService offerService;

    private final UUID applicationId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private final AuthenticatedUser actor =
            new AuthenticatedUser(20, "hr.user", "HR_MANAGER", TENANT, Set.of("offer.manage", "candidate.view"));

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("delete from offers");

        CurrentRequestTokenResolver resolver = new CurrentRequestTokenResolver();
        RestClient.Builder app = RestClient.builder().baseUrl(APP_URL);
        RestClient.Builder candidate = RestClient.builder().baseUrl(CANDIDATE_URL);
        RestClient.Builder job = RestClient.builder().baseUrl(JOB_URL);
        applicationServer = MockRestServiceServer.bindTo(app).build();
        candidateServer = MockRestServiceServer.bindTo(candidate).build();
        jobServer = MockRestServiceServer.bindTo(job).build();

        offerService = new OfferService(offerRepository,
                new ApplicationServiceClientImpl(app.build(), resolver),
                new CandidateServiceClientImpl(candidate.build(), resolver),
                new JobServiceClientImpl(job.build(), resolver),
                offerMapper,
                applicationContext.getBean(OfferCreationTransaction.class));

        // The inbound staff request, as the servlet container binds it.
        MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.setCookies(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, CALLER_JWT));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void create_forwardsCallerJwtToAllThreeServices_andSnapshotsTheirData() {
        applicationServer.expect(requestTo(APP_URL + "/api/v1/applications/" + applicationId))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + CALLER_JWT))
                .andRespond(withSuccess("""
                        {"status":"success","message":null,"data":{"id":"%s","tenantId":"%s",
                         "candidateId":501,"jobId":"%s","status":"NEGOTIATION"}}"""
                        .formatted(applicationId, TENANT, jobId), MediaType.APPLICATION_JSON));
        candidateServer.expect(requestTo(CANDIDATE_URL + "/api/v1/candidates/501"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + CALLER_JWT))
                .andRespond(withSuccess("""
                        {"status":"success","message":null,"data":{"id":501,"tenantId":"%s",
                         "name":"Asha Candidate","email":"asha@example.com"}}"""
                        .formatted(TENANT), MediaType.APPLICATION_JSON));
        jobServer.expect(requestTo(JOB_URL + "/api/v1/jobs/" + jobId))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + CALLER_JWT))
                .andRespond(withSuccess("""
                        {"id":"%s","tenantId":"%s","title":"Backend Engineer","employmentType":"PART_TIME",
                         "status":"OPEN","numberOfPositions":2}"""
                        .formatted(jobId, TENANT), MediaType.APPLICATION_JSON));

        OfferResponse offer = offerService.create(request("PART_TIME"), actor);

        applicationServer.verify();
        candidateServer.verify();
        jobServer.verify();
        assertEquals(501, offer.candidateId());
        assertEquals(jobId, offer.jobId());
        assertEquals("Asha Candidate", offer.candidateName());
        assertEquals("Backend Engineer", offer.jobTitle());
        assertEquals(EmploymentType.PART_TIME, offer.employmentType());
        assertEquals(OfferStatus.PENDING, offer.status());
        assertEquals(20, offer.creatorUserId());
        assertEquals(1, jdbcTemplate.queryForObject("select count(*) from offers", Integer.class));
    }

    @Test
    void create_downstreamFailure_keepsPhase3Mapping_andStoresNothing() {
        applicationServer.expect(requestTo(APP_URL + "/api/v1/applications/" + applicationId))
                .andRespond(withServerError());

        assertThrows(ExternalServiceUnavailableException.class,
                () -> offerService.create(request("FULL_TIME"), actor));
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from offers", Integer.class));
    }

    @Test
    void offerServiceOwnsOnlyItsOwnDatabase() {
        // One DataSource, pointing at the offer test database...
        assertEquals(1, applicationContext.getBeansOfType(DataSource.class).size());
        assertEquals("offer_test_db", jdbcTemplate.queryForObject("select current_database()", String.class));

        // ...holding only offer-service's own tables...
        List<String> tables = jdbcTemplate.queryForList(
                "select table_name from information_schema.tables where table_schema = current_schema() order by 1",
                String.class);
        assertEquals(List.of("audit_outbox", "flyway_schema_history", "offer_notification_outbox", "offer_outbox",
                "offer_review_link_refs", "offers", "rate_card_events", "rate_card_versions", "rate_cards"), tables);

        // ...and no configuration anywhere that names another service's database.
        for (var source : environment.getPropertySources()) {
            if (source instanceof EnumerablePropertySource<?> enumerable) {
                Arrays.stream(enumerable.getPropertyNames())
                        .map(name -> String.valueOf(enumerable.getProperty(name)))
                        .forEach(value -> {
                            for (String foreignDb : List.of("auth_db", "job_db", "candidate_db",
                                    "application_db", "document_db", "interview_db")) {
                                assertFalse(value.contains(foreignDb), "Configuration references " + foreignDb);
                            }
                        });
            }
        }
    }

    private CreateOfferRequest request(String employmentType) {
        CreateOfferRequest request = new CreateOfferRequest();
        request.setApplicationId(applicationId);
        request.setSalary(new BigDecimal("1800000.00"));
        request.setCurrency("INR");
        request.setEmploymentType(employmentType);
        request.setExpiresAt(OffsetDateTime.now(OfferService.PROJECT_ZONE).plusDays(5));
        return request;
    }
}
