package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.repository.NotificationRepository;
import com.handigital.talenthiring.notificationservice.service.NotificationDispatcher;
import com.handigital.talenthiring.notificationservice.template.RenderedContent;
import com.handigital.talenthiring.notificationservice.template.TemplateRenderer;
import com.handigital.talenthiring.notificationservice.template.TemplateResolver;
import com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.security.KeyPair;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.handigital.talenthiring.notificationservice.securelink.SecureLinkReferenceTest.JWT;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole secure-link contract against the real application and database:
 *
 *   intake stores only {"review": {"resolver": "offer-service", "linkRef": "<opaque>"}}
 *   → stored reference parsed back → test-only Offer resolver returns the
 *     transient https://.../offers/review?token=<JWT>
 *   → URL policy → production OFFER_REVIEW_LINK template renders it
 *   → the notification is dispatched (unchanged Step 7, logging provider)
 *
 * after which no table row and no log line contains the JWT or the URL.
 * The resolver here is a stand-in: no real Offer resolver exists yet (10B).
 */
@SpringBootTest(properties = "notification.secure-links.offer-review.allowed-hosts=careers.example.test")
@AutoConfigureMockMvc
@Import(SecureLinkFlowIntegrationTest.TestOfferResolver.class)
@ExtendWith(OutputCaptureExtension.class)
class SecureLinkFlowIntegrationTest {

    private static final KeyPair OFFER_SERVICE_KEYS = rsa(2048);
    private static final String TENANT = "tenant-a";
    private static final String OFFER_URL = "https://careers.example.test/offers/review?token=" + JWT;

    @DynamicPropertySource
    static void offerServicePublicKey(DynamicPropertyRegistry registry) {
        registry.add("offer-service.jwt.public-key", () -> ServiceTokens.publicKeyPem(OFFER_SERVICE_KEYS));
    }

    /** Test-only stand-in for the future Offer Service resolver. */
    @TestConfiguration(proxyBeanMethods = false)
    static class TestOfferResolver {

        @Bean
        SecureLinkResolver offerServiceResolver() {
            return new SecureLinkResolver() {
                public String name() { return "offer-service"; }
                public String resolve(String tenantId, String linkName, String linkRef) {
                    return TENANT.equals(tenantId) && "review".equals(linkName) && "offer-7f3c9a2b".equals(linkRef)
                            ? OFFER_URL : null;
                }
            };
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private SecureLinkService secureLinkService;
    @Autowired private TemplateResolver templateResolver;
    @Autowired private TemplateRenderer templateRenderer;
    @Autowired private NotificationDispatcher dispatcher;

    private final UUID eventId = UUID.randomUUID();

    @BeforeEach
    void emptyTables() {
        jdbcTemplate.update("delete from delivery_attempts");
        jdbcTemplate.update("delete from notifications");
    }

    @Test
    void transientLinkIsRendered_butNeverPersistedOrLogged(CapturedOutput output) throws Exception {
        // 1. Intake: only the opaque reference arrives and is stored.
        mockMvc.perform(post("/internal/v1/notifications")
                        .header("Authorization", "Bearer " + sign(validClaims(eventId), OFFER_SERVICE_KEYS.getPrivate()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonMapper.writeValueAsString(intakeBody())))
                .andExpect(status().isAccepted());
        Notification stored = notificationRepository.findByTenantIdAndId(TENANT,
                jdbcTemplate.queryForObject("select id from notifications", UUID.class)).orElseThrow();
        assertTrue(jdbcTemplate.queryForObject("""
                select secure_links = '{"review": {"resolver": "offer-service", "linkRef": "offer-7f3c9a2b"}}'::jsonb
                from notifications""", Boolean.class));

        // 2. Delivery time: stored reference → resolver → policy → transient link.
        Map<String, ResolvedSecureLink> links = secureLinkService.resolveForTemplate(TENANT,
                stored.getNotificationType(), StoredSecureLinks.parse(jsonMapper, stored.getSecureLinks()));

        // 3. Render the production template with stored variables + the transient link.
        Map<String, Object> values = new HashMap<>(jsonMapper.readValue(stored.getVariables(), Map.class));
        values.putAll(links);
        RenderedContent content = templateRenderer.render(
                templateResolver.resolve(TENANT, stored.getNotificationType(), "en", stored.getTemplateVersion()), values);
        assertTrue(content.textBody().contains(OFFER_URL), "the transient link reaches the rendered message");

        // 4. The unchanged dispatcher runs too (logging provider, content still null in Step 7/8).
        assertEquals(NotificationDispatcher.Outcome.SENT, dispatcher.dispatch(TENANT, stored.getId()).outcome());

        // Nothing stored anywhere holds the token or the URL.
        for (String table : List.of("notifications", "delivery_attempts")) {
            for (String row : jdbcTemplate.queryForList("select row_to_json(t)::text from " + table + " t", String.class)) {
                assertFalse(row.contains("eyJ"), table + " holds a JWT: " + row);
                assertFalse(row.contains("/offers/review"), table + " holds the review URL: " + row);
                assertFalse(row.contains("token="), table + " holds a token parameter: " + row);
            }
        }
        assertFalse(stored.getVariables().contains("eyJ"));
        assertFalse(stored.getSecureLinks().contains("eyJ"));
        assertFalse(stored.toString().contains("eyJ"));

        // And no log line does either.
        assertFalse(output.getAll().contains("eyJ"), "JWT logged");
        assertFalse(output.getAll().contains(OFFER_URL), "URL logged");
        assertFalse(output.getAll().contains("/offers/review?"), "URL logged");
    }

    @Test
    void productionWiring_registersOnlyTheOfferReviewAndCandidateActivationRules() {
        assertTrue(secureLinkService.resolveForTemplate(TENANT, "OTHER_TYPE", Map.of()).isEmpty());
        SecureLinkException unknown = assertThrows(SecureLinkException.class, () -> secureLinkService.resolveForTemplate(
                TENANT, "OFFER_REVIEW_LINK", Map.of("review", new SecureLinkReference("payroll-service", "review", "x"))));
        assertEquals(SecureLinkException.Code.UNSUPPORTED_RESOLVER, unknown.getCode());
        // auth-service is registered (CANDIDATE_ACTIVATION), but never for an Offer review link.
        SecureLinkException mismatch = assertThrows(SecureLinkException.class, () -> secureLinkService.resolveForTemplate(
                TENANT, "OFFER_REVIEW_LINK", Map.of("review", new SecureLinkReference("auth-service", "review", "x"))));
        assertEquals(SecureLinkException.Code.RESOLVER_MISMATCH, mismatch.getCode());
        // ...and offer-service never for an activation link.
        SecureLinkException reverse = assertThrows(SecureLinkException.class, () -> secureLinkService.resolveForTemplate(
                TENANT, "CANDIDATE_ACTIVATION",
                Map.of("activation", new SecureLinkReference("offer-service", "activation", "x"))));
        assertEquals(SecureLinkException.Code.RESOLVER_MISMATCH, reverse.getCode());
    }

    private Map<String, Object> intakeBody() {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("type", "CANDIDATE");
        recipient.put("id", "501");
        recipient.put("email", "candidate@example.com");
        recipient.put("name", "Asha Candidate");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId.toString());
        body.put("sourceService", "offer-service");
        body.put("notificationType", "OFFER_REVIEW_LINK");
        body.put("templateVersion", 1);
        body.put("recipient", recipient);
        body.put("variables", Map.of("candidateName", "Asha Candidate", "jobTitle", "Backend Engineer",
                "offerExpiresAt", "20 October 2026, 6:30 PM IST"));
        body.put("secureLinks", Map.of("review", Map.of("resolver", "offer-service", "linkRef", "offer-7f3c9a2b")));
        body.put("occurredAt", "2026-10-07T09:15:30+05:30");
        return body;
    }
}
