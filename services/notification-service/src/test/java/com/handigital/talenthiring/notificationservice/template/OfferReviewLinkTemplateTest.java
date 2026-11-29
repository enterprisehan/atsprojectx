package com.handigital.talenthiring.notificationservice.template;

import com.handigital.talenthiring.notificationservice.template.TemplateException.Code;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The first production template, OFFER_REVIEW_LINK v1 (en), loaded from the
 * real production location through the unchanged Step 9A catalog, resolver,
 * validator and renderer.
 */
class OfferReviewLinkTemplateTest {

    private static final String PRODUCTION_LOCATION = "classpath*:notification-templates/**/*.json";
    private static final Path SOURCE = Path.of("src/main/resources/notification-templates/OFFER_REVIEW_LINK/v1-en.json");
    private static final String KEY = "OFFER_REVIEW_LINK";
    private static final String REVIEW_LINK = "https://careers.example.test/offers/review/7f3c9a2b";

    private final ClasspathTemplateCatalog catalog = new ClasspathTemplateCatalog(PRODUCTION_LOCATION);
    private final TemplateResolver resolver = new TemplateResolver(catalog, "en");
    private final TemplateRenderer renderer = new TemplateRenderer();

    // ================================================================ LOADING

    @Test
    void productionCatalog_loadsExactlyThisTemplate() {
        // OFFER_REVIEW_LINK and CANDIDATE_ACTIVATION ship; exactly one of them is this key.
        assertEquals(2, catalog.size());
        assertEquals(1, catalog.find(null, KEY, "en").size());
        TemplateDefinition template = catalog.find(null, KEY, "en").getFirst();
        assertTrue(template.isPlatform());
        assertEquals(1, template.version());
        assertEquals("en", template.locale());
        assertTrue(template.active());
        assertTrue(template.defaultVersion());
        assertNotNull(template.htmlBody());
    }

    @Test
    void declaresExactlyTheFourBusinessVariables() {
        assertEquals(Set.of("candidateName", "jobTitle", "offerExpiresAt", "reviewLink"),
                resolver.resolve(null, KEY, "en", 1).variables());
    }

    // ============================================================= RESOLUTION

    @Test
    void resolvesExplicitVersion1_forATenant_viaThePlatformDefault() {
        TemplateDefinition template = resolver.resolve("tenant-a", KEY, "en", 1);

        assertEquals(KEY, template.key());
        assertEquals(1, template.version());
        assertEquals("en", template.locale());
        assertNull(template.tenantId(), "no tenant overrides exist: the platform template serves every tenant");
    }

    @Test
    void defaultVersionResolution_andLocaleFallback() {
        assertEquals(1, resolver.resolve("tenant-a", KEY, "en", null).version());
        assertEquals(1, resolver.resolve(null, KEY, "en-IN", null).version());
        assertEquals("en", resolver.resolve(null, KEY, "hi", null).locale());
    }

    @Test
    void unknownExplicitVersion_isNotFound_neverVersion1() {
        assertEquals(Code.TEMPLATE_NOT_FOUND,
                assertThrows(TemplateException.class, () -> resolver.resolve(null, KEY, "en", 2)).getCode());
    }

    // ============================================================== RENDERING

    @Test
    void rendersSubjectTextAndHtml() {
        RenderedContent content = render(values());

        assertEquals("Your offer is ready to review", content.subject());
        assertEquals("""
                Hello Asha Candidate,

                An offer for the Backend Engineer position is ready for you to review.

                You can review the offer here:
                https://careers.example.test/offers/review/7f3c9a2b

                This offer is open until 20 October 2026, 6:30 PM IST.

                If you were not expecting this message, please contact the hiring team handling your application.

                Kind regards,
                The Hiring Team""", content.textBody());
        assertTrue(content.htmlBody().contains("<p>Hello Asha Candidate,</p>"));
        assertTrue(content.htmlBody().contains("<strong>Backend Engineer</strong>"));
        assertTrue(content.htmlBody().contains("<br>" + REVIEW_LINK + "</p>"));
        assertTrue(content.htmlBody().contains("open until 20 October 2026, 6:30 PM IST."));
    }

    @Test
    void reviewLinkIsNeverPlacedInAnHtmlAttribute() throws IOException {
        String source = Files.readString(SOURCE, StandardCharsets.UTF_8);

        assertFalse(source.contains("href"), "no attribute receives a variable");
        assertFalse(source.contains("=\\\"{{"), "no attribute receives a variable");
    }

    @Test
    void htmlEscaping_appliesToEveryVariable() {
        Map<String, Object> values = values();
        values.put("candidateName", "<b>Asha</b> & \"co\"");
        values.put("jobTitle", "<script>alert(1)</script>");
        values.put("offerExpiresAt", "soon' onmouseover='x");
        values.put("reviewLink", "https://careers.example.test/r?a=1&b=<x>");

        String html = render(values).htmlBody();

        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("<b>Asha</b>"));
        assertFalse(html.contains("' onmouseover='"));
        assertTrue(html.contains("&lt;b&gt;Asha&lt;/b&gt; &amp; &quot;co&quot;"));
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"));
        assertTrue(html.contains("a&#61;1&amp;b&#61;&lt;x&gt;"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"candidateName", "jobTitle", "offerExpiresAt", "reviewLink"})
    void everyVariableIsRequired(String missing) {
        Map<String, Object> values = values();
        values.remove(missing);

        TemplateException failure = assertThrows(TemplateException.class, () -> render(values));
        assertEquals(Code.MISSING_VARIABLE, failure.getCode());
        assertTrue(failure.getMessage().contains("'" + missing + "'"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"salary", "offerId", "token", "candidateEmail"})
    void undeclaredVariable_isRejected(String extra) {
        Map<String, Object> values = values();
        values.put(extra, "x");

        assertEquals(Code.UNKNOWN_VARIABLE, assertThrows(TemplateException.class, () -> render(values)).getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJvZmZlciJ9.c2lnbmF0dXJl",
            "https://careers.example.test/offer-review?token=eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJvZmZlciJ9.c2ln"
    })
    void reviewLinkCarryingAJwt_isRejected_withoutEchoingIt(String link) {
        Map<String, Object> values = values();
        values.put("reviewLink", link);

        TemplateException failure = assertThrows(TemplateException.class, () -> render(values));
        assertEquals(Code.INVALID_VARIABLE_VALUE, failure.getCode());
        assertFalse(failure.getMessage().contains("eyJ"), failure.getMessage());
    }

    // ============================================================ SOURCE AUDIT

    @Test
    void templateSourceContainsNoUrlCredentialOrSensitiveTerm() throws IOException {
        String source = Files.readString(SOURCE, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);

        for (String forbidden : List.of("://", "www.", "token", "jti", "bearer", "eyj", "jwt", "password",
                "secret", "salary", "ctc", "javascript", "data:", "[", "](")) {
            assertFalse(source.replace("\"variables\": [", "").contains(forbidden), "template contains '" + forbidden + "'");
        }
    }

    @Test
    void templatePassesTheUnchangedValidator() {
        assertDoesNotThrow(() -> TemplateValidator.validate(catalog.find(null, KEY, "en").getFirst()));
    }

    // ================================================================ helpers

    private RenderedContent render(Map<String, Object> values) {
        return renderer.render(resolver.resolve(null, KEY, "en", 1), values);
    }

    private static Map<String, Object> values() {
        Map<String, Object> values = new HashMap<>();
        values.put("candidateName", "Asha Candidate");
        values.put("jobTitle", "Backend Engineer");
        values.put("offerExpiresAt", "20 October 2026, 6:30 PM IST");
        values.put("reviewLink", REVIEW_LINK);
        return values;
    }
}
