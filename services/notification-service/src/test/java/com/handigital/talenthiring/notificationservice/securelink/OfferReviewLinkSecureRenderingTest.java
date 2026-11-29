package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.template.ClasspathTemplateCatalog;
import com.handigital.talenthiring.notificationservice.template.RenderedContent;
import com.handigital.talenthiring.notificationservice.template.TemplateDefinition;
import com.handigital.talenthiring.notificationservice.template.TemplateException;
import com.handigital.talenthiring.notificationservice.template.TemplateRenderer;
import com.handigital.talenthiring.notificationservice.template.TemplateResolver;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.handigital.talenthiring.notificationservice.securelink.SecureLinkReferenceTest.JWT;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The future delivery flow for the production OFFER_REVIEW_LINK template:
 * opaque reference → resolver → transient Offer URL (signed token included) →
 * renderer. Only a ResolvedSecureLink may carry the token, and only into
 * {{reviewLink}}; a plain string with a JWT is still refused.
 */
class OfferReviewLinkSecureRenderingTest {

    private static final String HOST = "careers.example.test";
    private static final String OFFER_URL = "https://" + HOST + "/offers/review?token=" + JWT;

    private final TemplateDefinition template = new TemplateResolver(
            new ClasspathTemplateCatalog("classpath*:notification-templates/**/*.json"), "en")
            .resolve("tenant-a", "OFFER_REVIEW_LINK", "en", 1);
    private final TemplateRenderer renderer = new TemplateRenderer();

    @Test
    void resolvedOfferLink_rendersIntoTextAndHtml() {
        Map<String, Object> values = new HashMap<>(businessVariables());
        values.putAll(resolvedLinks(OFFER_URL));

        RenderedContent content = renderer.render(template, values);

        assertTrue(content.textBody().contains("You can review the offer here:\n" + OFFER_URL + "\n"));
        assertTrue(content.htmlBody().contains("<br>" + OFFER_URL.replace("=", "&#61;") + "</p>"));
        assertFalse(content.htmlBody().contains("href"), "the link stays text, as in Step 9B");
        assertEquals("Your offer is ready to review", content.subject());
    }

    @Test
    void plainStringJwtLink_isStillRefused() {
        Map<String, Object> values = new HashMap<>(businessVariables());
        values.put("reviewLink", OFFER_URL);

        assertEquals(TemplateException.Code.INVALID_VARIABLE_VALUE,
                assertThrows(TemplateException.class, () -> renderer.render(template, values)).getCode());
    }

    @Test
    void resolvedLinkCannotFillAnyOtherVariable() {
        ResolvedSecureLink link = resolvedLinks(OFFER_URL).get("reviewLink");
        Map<String, Object> values = new HashMap<>(businessVariables());
        values.put("reviewLink", "https://careers.example.test/offers/review/plain");
        values.put("candidateName", link);

        TemplateException failure = assertThrows(TemplateException.class, () -> renderer.render(template, values));
        assertEquals(TemplateException.Code.INVALID_VARIABLE_VALUE, failure.getCode());
        assertFalse(failure.getMessage().contains("eyJ"));
    }

    @Test
    void step9bPlainLinkRendering_isUnchanged() {
        Map<String, Object> values = new HashMap<>(businessVariables());
        values.put("reviewLink", "https://careers.example.test/offers/review/7f3c9a2b");

        assertTrue(renderer.render(template, values).textBody().contains("https://careers.example.test/offers/review/7f3c9a2b"));
    }

    private static Map<String, Object> businessVariables() {
        return Map.of("candidateName", "Asha Candidate", "jobTitle", "Backend Engineer",
                "offerExpiresAt", "20 October 2026, 6:30 PM IST");
    }

    private static Map<String, ResolvedSecureLink> resolvedLinks(String url) {
        SecureLinkService service = new SecureLinkService(
                SecureLinkRules.production(new OfferReviewUrlPolicy(Set.of(HOST), OfferReviewUrlPolicy.DEFAULT_PATH)),
                List.of(new SecureLinkResolver() {
                    public String name() { return "offer-service"; }
                    public String resolve(String tenantId, String linkName, String linkRef) { return url; }
                }));
        return service.resolveForTemplate("tenant-a", "OFFER_REVIEW_LINK",
                Map.of("review", new SecureLinkReference("offer-service", "review", "offer-7f3c9a2b")));
    }
}
