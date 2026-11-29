package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.offerservice.security.PublicOfferTokenService;
import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Candidate-facing offer link, end to end: real security chain, real
 * services, real Testcontainers PostgreSQL. The downstream clients are mocked
 * only to prove the public flow never calls them.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PublicOfferIntegrationTest {

    private static final String REVIEW = "/api/v1/offers/public/review";
    private static final String RESPOND = "/api/v1/offers/public/respond";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final int HR_ID = 20;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private PublicOfferTokenService tokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${offer.public-token.secret}")
    private String publicTokenSecret;

    @Value("${frontend.base-url}")
    private String frontendBaseUrl;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from offers");
    }

    // ============================================================ LINK (staff)

    @Test
    void issueLink_returnsFrontendReviewUrl_andStoresOnlyTheJti() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));

        String token = issueLinkToken(offer.getId());

        String storedJti = jti(offer.getId());
        assertNotNull(storedJti);
        assertEquals(tokenService.verify(token).jti(), storedJti);
        // The raw token is in no column of the row.
        Map<String, Object> row = jdbcTemplate.queryForMap("select * from offers where id = ?", offer.getId());
        row.values().forEach(value -> assertFalse(String.valueOf(value).contains(token)));
        assertFalse(storedJti.contains("."), "a JTI, not a JWT");
    }

    @Test
    void issueLink_isPrivate_andFollowsOfferVisibility() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String path = "/api/v1/offers/" + offer.getId() + "/public-link";

        mockMvc.perform(post(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(post(path).header("Authorization", "Bearer "
                        + TestJwtIssuer.accessToken(HR_ID, "v", "HR_MANAGER", TENANT_A, Set.of("offer.view"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(path).header("Authorization", "Bearer " + hrToken(TENANT_B)))
                .andExpect(status().isNotFound());
        assertNull(jti(offer.getId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTED", "DECLINED", "WITHDRAWN"})
    void issueLink_onlyForPendingOffers(String status) throws Exception {
        Offer offer = newOffer(TENANT_A);
        offer.setStatus(OfferStatus.valueOf(status));
        offer = offerRepository.save(offer);

        mockMvc.perform(post("/api/v1/offers/" + offer.getId() + "/public-link")
                        .header("Authorization", "Bearer " + hrToken(TENANT_A)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_NOT_PENDING"));
        assertNull(jti(offer.getId()));
    }

    @Test
    void issueLink_refusedForExpiredOffer() throws Exception {
        Offer offer = newOffer(TENANT_A);
        offer.setExpiresAt(OffsetDateTime.now(IST).minusMinutes(1));
        offer = offerRepository.save(offer);

        mockMvc.perform(post("/api/v1/offers/" + offer.getId() + "/public-link")
                        .header("Authorization", "Bearer " + hrToken(TENANT_A)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_EXPIRED"));
    }

    @Test
    void reissuingLink_revokesThePreviousOne() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String first = issueLinkToken(offer.getId());
        String second = issueLinkToken(offer.getId());

        review(first).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"));
        review(second).andExpect(status().isOk());
    }

    // ================================================================= REVIEW

    @Test
    void review_validToken_returnsOnlyCandidateFacingFields_withoutStaffJwt() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());

        review(token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.candidateName").value("Asha Candidate"))
                .andExpect(jsonPath("$.data.jobTitle").value("Backend Engineer"))
                .andExpect(jsonPath("$.data.employmentType").value("FULL_TIME"))
                .andExpect(jsonPath("$.data.salary").value(2400000.00))
                .andExpect(jsonPath("$.data.currency").value("INR"))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.expiresAt").value(notNullValue()))
                .andExpect(jsonPath("$.data.expired").value(false))
                .andExpect(jsonPath("$.data.actionable").value(true))
                .andExpect(jsonPath("$.data.tenantId").doesNotExist())
                .andExpect(jsonPath("$.data.publicTokenJti").doesNotExist())
                .andExpect(jsonPath("$.data.creatorUserId").doesNotExist())
                .andExpect(jsonPath("$.data.createdByName").doesNotExist())
                .andExpect(jsonPath("$.data.id").doesNotExist())
                .andExpect(jsonPath("$.data.applicationId").doesNotExist())
                .andExpect(jsonPath("$.data.candidateId").doesNotExist())
                .andExpect(jsonPath("$.data.jobId").doesNotExist());
    }

    @Test
    void review_missingToken_is400() throws Exception {
        mockMvc.perform(get(REVIEW))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_MISSING"));
        mockMvc.perform(get(REVIEW).param("token", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_MISSING"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"garbage", "a.b.c"})
    void review_malformedToken_is400Generic(String token) throws Exception {
        review(token)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"))
                .andExpect(jsonPath("$.message").value("This offer link is invalid or has been replaced."));
    }

    @Test
    void review_invalidSignature_is400Generic() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());
        String tampered = tamperSignature(token);

        review(tampered).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"));
        String foreign = new PublicOfferTokenService("another-secret-that-is-long-enough-0123456789",
                java.time.Duration.ofDays(1)).issue(offer.getId(), TENANT_A).token();
        review(foreign).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"));
    }

    @Test
    void review_expiredToken_is400Expired() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String jti = UUID.randomUUID().toString();
        setJti(offer.getId(), jti);

        review(forge(jti, offer.getId(), TENANT_A, "offer_review", Instant.now().minusSeconds(60)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_EXPIRED"));
    }

    @Test
    void review_unknownJti_is400Generic() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        issueLinkToken(offer.getId());

        review(forge(UUID.randomUUID().toString(), offer.getId(), TENANT_A, "offer_review", inOneHour()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"));
    }

    @Test
    void review_withdrawnOffer_is410() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/v1/offers/" + offer.getId() + "/withdraw")
                        .header("Authorization", "Bearer " + hrToken(TENANT_A)))
                .andExpect(status().isOk());

        review(token)
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value("OFFER_WITHDRAWN"));
    }

    @Test
    void review_expiredOffer_isViewableButNotActionable() throws Exception {
        Offer offer = newOffer(TENANT_A);
        offer.setExpiresAt(OffsetDateTime.now(IST).minusHours(1));
        offer = offerRepository.save(offer);

        review(directToken(offer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.expired").value(true))
                .andExpect(jsonPath("$.data.actionable").value(false));
    }

    @Test
    void review_afterAnswer_showsOutcomeButNotActionable() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());
        respond(token, "ACCEPT").andExpect(status().isOk());

        review(token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.acceptedAt").value(notNullValue()))
                .andExpect(jsonPath("$.data.actionable").value(false));
    }

    // ================================================================ RESPOND

    @Test
    void respond_accept_movesPendingToAccepted() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());
        OffsetDateTime updatedBefore = updatedAt(offer.getId());

        respond(token, "ACCEPT")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Offer accepted"))
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.acceptedAt").value(notNullValue()))
                .andExpect(jsonPath("$.data.declinedAt").value(nullValue()))
                .andExpect(jsonPath("$.data.actionable").value(false));

        Map<String, Object> row = row(offer.getId());
        assertEquals("ACCEPTED", row.get("status"));
        assertNotNull(row.get("accepted_at"));
        assertNull(row.get("declined_at"));
        assertNull(row.get("withdrawn_at"));
        assertTrue(updatedAt(offer.getId()).isAfter(updatedBefore));
        verifyNoInteractions(applicationServiceClient, candidateServiceClient, jobServiceClient);
    }

    @Test
    void respond_decline_movesPendingToDeclined() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());

        respond(token, "DECLINE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Offer declined"))
                .andExpect(jsonPath("$.data.status").value("DECLINED"))
                .andExpect(jsonPath("$.data.declinedAt").value(notNullValue()))
                .andExpect(jsonPath("$.data.acceptedAt").value(nullValue()));

        Map<String, Object> row = row(offer.getId());
        assertEquals("DECLINED", row.get("status"));
        assertNotNull(row.get("declined_at"));
        assertNull(row.get("accepted_at"));
        assertNull(row.get("withdrawn_at"));
        verifyNoInteractions(applicationServiceClient, candidateServiceClient, jobServiceClient);
    }

    @ParameterizedTest
    @CsvSource({"ACCEPT, ACCEPT", "ACCEPT, DECLINE", "DECLINE, ACCEPT", "DECLINE, DECLINE"})
    void respond_secondAnswer_is409_andFirstAnswerStands(String first, String second) throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());
        respond(token, first).andExpect(status().isOk());
        Map<String, Object> afterFirst = row(offer.getId());

        respond(token, second)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_ALREADY_RESPONDED"));

        assertEquals(afterFirst, row(offer.getId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPT", "DECLINE"})
    void respond_withdrawnOffer_is410_andUnchanged(String decision) throws Exception {
        Offer offer = newOffer(TENANT_A);
        offer.setStatus(OfferStatus.WITHDRAWN);
        offer.setWithdrawnAt(OffsetDateTime.now(IST));
        offer = offerRepository.save(offer);
        String token = directToken(offer);

        respond(token, decision)
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value("OFFER_WITHDRAWN"));
        assertEquals("WITHDRAWN", row(offer.getId()).get("status"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPT", "DECLINE"})
    void respond_expiredOffer_is409_andUnchanged(String decision) throws Exception {
        Offer offer = newOffer(TENANT_A);
        offer.setExpiresAt(OffsetDateTime.now(IST).minusMinutes(5));
        offer = offerRepository.save(offer);

        respond(directToken(offer), decision)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_EXPIRED"));
        Map<String, Object> row = row(offer.getId());
        assertEquals("PENDING", row.get("status"));
        assertNull(row.get("accepted_at"));
        assertNull(row.get("declined_at"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Accepted", "accept", "ACCEPTED", "WITHDRAW", "PENDING", "MAYBE", ""})
    void respond_invalidDecision_is400_andUnchanged(String decision) throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());

        respond(token, decision)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_DECISION"));
        assertEquals("PENDING", row(offer.getId()).get("status"));
    }

    @Test
    void respond_missingDecision_is400() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());

        postRespond("{\"token\":\"" + token + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_DECISION"));
    }

    @Test
    void respond_missingOrInvalidOrExpiredToken_isRejected() throws Exception {
        postRespond("{\"decision\":\"ACCEPT\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_MISSING"));
        respond("garbage", "ACCEPT")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"));

        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String jti = UUID.randomUUID().toString();
        setJti(offer.getId(), jti);
        respond(forge(jti, offer.getId(), TENANT_A, "offer_review", Instant.now().minusSeconds(1)), "ACCEPT")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_EXPIRED"));
        assertEquals("PENDING", row(offer.getId()).get("status"));
    }

    @Test
    void respond_ignoresClientSuppliedIdentityAndStatusFields() throws Exception {
        Offer target = offerRepository.save(newOffer(TENANT_A));
        Offer other = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(target.getId());

        postRespond("""
                {"token":"%s","decision":"DECLINE","status":"ACCEPTED","tenantId":"%s",
                 "offerId":"%s","applicationId":"%s","candidateId":999,"creatorUserId":1}"""
                .formatted(token, TENANT_B, other.getId(), other.getApplicationId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DECLINED"));

        assertEquals("DECLINED", row(target.getId()).get("status"));
        assertEquals("PENDING", row(other.getId()).get("status"));
    }

    @Test
    void respond_concurrentAnswers_exactlyOneWins_finalStateConsistent() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());

        List<Integer> statuses = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                String decision = i % 2 == 0 ? "ACCEPT" : "DECLINE";
                futures.add(pool.submit(() -> {
                    start.await();
                    return respond(token, decision).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, statuses.stream().filter(s -> s == 200).count(), statuses::toString);
        assertEquals(7, statuses.stream().filter(s -> s == 409).count(), statuses::toString);
        Map<String, Object> row = row(offer.getId());
        String finalStatus = (String) row.get("status");
        assertTrue(Set.of("ACCEPTED", "DECLINED").contains(finalStatus));
        // Exactly one outcome timestamp, matching the outcome.
        assertEquals("ACCEPTED".equals(finalStatus), row.get("accepted_at") != null);
        assertEquals("DECLINED".equals(finalStatus), row.get("declined_at") != null);
        assertNull(row.get("withdrawn_at"));
    }

    // ===================================================== TOKEN MANIPULATION

    @Test
    void tokenForOneOffer_cannotReachAnother_evenWithTheSecret() throws Exception {
        Offer a = offerRepository.save(newOffer(TENANT_A));
        Offer b = offerRepository.save(newOffer(TENANT_A));
        String tokenA = issueLinkToken(a.getId());
        String jtiA = tokenService.verify(tokenA).jti();

        // A's live JTI, but claiming to be B: the stored association does not match.
        respond(forge(jtiA, b.getId(), TENANT_A, "offer_review", inOneHour()), "ACCEPT")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"));
        assertEquals("PENDING", row(a.getId()).get("status"));
        assertEquals("PENDING", row(b.getId()).get("status"));
    }

    @Test
    void tokenCannotCrossTenants() throws Exception {
        Offer a = offerRepository.save(newOffer(TENANT_A));
        String jtiA = tokenService.verify(issueLinkToken(a.getId())).jti();

        review(forge(jtiA, a.getId(), TENANT_B, "offer_review", inOneHour()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"));
        respond(forge(jtiA, a.getId(), TENANT_B, "offer_review", inOneHour()), "ACCEPT")
                .andExpect(status().isBadRequest());
        assertEquals("PENDING", row(a.getId()).get("status"));
    }

    @Test
    void offerIdAlone_isNeverACredential() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        issueLinkToken(offer.getId());

        review(offer.getId().toString()).andExpect(status().isBadRequest());
        mockMvc.perform(get(REVIEW).param("offerId", offer.getId().toString()))
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_MISSING"));
    }

    // =============================================================== SECURITY

    @Test
    void staffJwt_isNotAPublicCredential() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        issueLinkToken(offer.getId());
        String staff = hrToken(TENANT_A);

        review(staff).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_INVALID"));
        mockMvc.perform(get(REVIEW).header("Authorization", "Bearer " + staff))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("PUBLIC_TOKEN_MISSING"));
    }

    @Test
    void publicToken_isNotAStaffCredential_privateEndpointsStayProtected() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());

        mockMvc.perform(get("/api/v1/offers").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/offers/" + offer.getId())
                        .cookie(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, token)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/offers/" + offer.getId())).andExpect(status().isUnauthorized());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/v1/offers/" + offer.getId() + "/withdraw").param("token", token))
                .andExpect(status().isUnauthorized());
        assertEquals("PENDING", row(offer.getId()).get("status"));
    }

    @Test
    void publicPaths_areOpenOnlyForTheirOwnMethod() throws Exception {
        mockMvc.perform(post(REVIEW)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(RESPOND)).andExpect(status().isUnauthorized());
    }

    @Test
    void errorResponses_neverLeakTokenOrParserDetail() throws Exception {
        Offer offer = offerRepository.save(newOffer(TENANT_A));
        String token = issueLinkToken(offer.getId());
        String tampered = tamperSignature(token);

        String body = review(tampered).andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(tampered));
        assertFalse(body.toLowerCase().contains("signature"));
        assertFalse(body.toLowerCase().contains("jwt"));
        assertFalse(body.contains(publicTokenSecret));
        assertFalse(body.contains("trace"));
    }

    // ================================================================ helpers

    private String issueLinkToken(UUID offerId) throws Exception {
        String url = com.jayway.jsonpath.JsonPath.read(
                mockMvc.perform(post("/api/v1/offers/" + offerId + "/public-link")
                                .header("Authorization", "Bearer " + hrToken(TENANT_A)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.offerId").value(offerId.toString()))
                        .andExpect(jsonPath("$.data.reviewUrl", startsWith(frontendBaseUrl + "/offers/review?token=")))
                        .andExpect(jsonPath("$.data.linkExpiresAt").value(notNullValue()))
                        .andExpect(jsonPath("$.data.token").doesNotExist())
                        .andReturn().getResponse().getContentAsString(),
                "$.data.reviewUrl");
        return URLDecoder.decode(url.substring(url.indexOf("token=") + 6), StandardCharsets.UTF_8);
    }

    /** Issues through the service and stores the JTI — for states the staff endpoint refuses to link. */
    private String directToken(Offer offer) {
        PublicOfferTokenService.IssuedToken issued = tokenService.issue(offer.getId(), offer.getTenantId());
        setJti(offer.getId(), issued.jti());
        return issued.token();
    }

    /** Correctly signed with the real secret — tests what the stored association adds on top of the signature. */
    private String forge(String jti, UUID offerId, String tenantId, String type, Instant expiresAt) {
        return Jwts.builder().id(jti).subject(offerId.toString())
                .claim("type", type).claim("tenantId", tenantId)
                .issuedAt(Date.from(expiresAt.minusSeconds(3600)))
                .expiration(Date.from(expiresAt))
                .signWith(Keys.hmacShaKeyFor(publicTokenSecret.getBytes(StandardCharsets.UTF_8)))
                .compact();
    }

    /** Changes one fully-significant character mid-signature (never just base64 padding bits). */
    private static String tamperSignature(String token) {
        int index = token.length() - 5;
        char replacement = token.charAt(index) == 'A' ? 'B' : 'A';
        return token.substring(0, index) + replacement + token.substring(index + 1);
    }

    private static Instant inOneHour() {
        return Instant.now().plusSeconds(3600);
    }

    private ResultActions review(String token) throws Exception {
        return mockMvc.perform(get(REVIEW).param("token", token));
    }

    private ResultActions respond(String token, String decision) throws Exception {
        return postRespond("{\"token\":\"" + token + "\",\"decision\":\"" + decision + "\"}");
    }

    private ResultActions postRespond(String json) throws Exception {
        return mockMvc.perform(post(RESPOND).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String hrToken(String tenantId) {
        return TestJwtIssuer.accessToken(HR_ID, "hr.user", "HR_MANAGER", tenantId,
                Set.of("offer.manage", "offer.view", "candidate.view"));
    }

    private static Offer newOffer(String tenantId) {
        Offer offer = new Offer(tenantId, UUID.randomUUID(), 501, UUID.randomUUID(), HR_ID, "hr.user",
                "Asha Candidate", "Backend Engineer", EmploymentType.FULL_TIME, new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(OffsetDateTime.now(IST).plusDays(7));
        return offer;
    }

    private void setJti(UUID offerId, String jti) {
        jdbcTemplate.update("update offers set public_token_jti = ? where id = ?", jti, offerId);
    }

    private String jti(UUID offerId) {
        return jdbcTemplate.queryForObject("select public_token_jti from offers where id = ?", String.class, offerId);
    }

    private Map<String, Object> row(UUID offerId) {
        return jdbcTemplate.queryForMap("select * from offers where id = ?", offerId);
    }

    private OffsetDateTime updatedAt(UUID offerId) {
        return jdbcTemplate.queryForObject("select updated_at from offers where id = ?", OffsetDateTime.class, offerId);
    }
}
