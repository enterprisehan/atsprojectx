package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException.Code;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.handigital.talenthiring.notificationservice.securelink.SecureLinkReferenceTest.JWT;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class SecureLinkServiceTest {

    private static final String HOST = "careers.example.test";
    private static final String OFFER_URL = "https://" + HOST + "/offers/review?token=" + JWT;
    private static final SecureLinkRules RULES = SecureLinkRules.production(
            new OfferReviewUrlPolicy(Set.of(HOST), OfferReviewUrlPolicy.DEFAULT_PATH));
    private static final Map<String, SecureLinkReference> REVIEW =
            Map.of("review", new SecureLinkReference("offer-service", "review", "offer-7f3c9a2b"));

    // ================================================================ SUCCESS

    @Test
    void offerReviewLink_resolvesToATransientLinkForReviewLink() {
        SecureLinkService service = service(resolver("offer-service", OFFER_URL));

        Map<String, ResolvedSecureLink> links = service.resolveForTemplate("tenant-a", "OFFER_REVIEW_LINK", REVIEW);

        assertEquals(Set.of("reviewLink"), links.keySet());
        ResolvedSecureLink link = links.get("reviewLink");
        assertEquals(OFFER_URL, link.url());
        assertEquals("review", link.linkName());
        assertFalse(link.toString().contains("eyJ"));
        assertFalse(link.toString().contains(HOST));
    }

    @Test
    void resolverReceivesTheTenantAndTheOpaqueReferenceOnly() {
        String[] seen = new String[3];
        SecureLinkService service = service(new SecureLinkResolver() {
            public String name() { return "offer-service"; }
            public String resolve(String tenantId, String linkName, String linkRef) {
                seen[0] = tenantId; seen[1] = linkName; seen[2] = linkRef;
                return OFFER_URL;
            }
        });

        service.resolveForTemplate("tenant-a", "OFFER_REVIEW_LINK", REVIEW);

        assertArrayEquals(new String[]{"tenant-a", "review", "offer-7f3c9a2b"}, seen);
    }

    @Test
    void typesWithoutLinks_needNone() {
        assertTrue(service().resolveForTemplate("tenant-a", "SOME_OTHER_TYPE", Map.of()).isEmpty());
        assertTrue(service().resolveForTemplate("tenant-a", "SOME_OTHER_TYPE", null).isEmpty());
    }

    // ============================================================== RESOLVERS

    @Test
    void unsupportedResolver_isRejected() {
        assertCode(Code.UNSUPPORTED_RESOLVER, service(resolver("offer-service", OFFER_URL)), "OFFER_REVIEW_LINK",
                Map.of("review", new SecureLinkReference("evil-service", "review", "ref")));
    }

    @Test
    void wrongResolverForOfferReviewLink_isRejected() {
        SecureLinkRules rules = new SecureLinkRules(List.of(
                new SecureLinkRule("OFFER_REVIEW_LINK", "review", "offer-service", "reviewLink", url -> { }),
                new SecureLinkRule("OTHER_TYPE", "confirm", "application-service", "confirmLink", url -> { })));
        SecureLinkService service = new SecureLinkService(rules, List.of(resolver("offer-service", OFFER_URL),
                resolver("application-service", OFFER_URL)));

        assertCode(Code.RESOLVER_MISMATCH, service, "OFFER_REVIEW_LINK",
                Map.of("review", new SecureLinkReference("application-service", "review", "ref")));
    }

    @Test
    void missingOrExtraLinks_areRejected() {
        SecureLinkService service = service(resolver("offer-service", OFFER_URL));

        assertCode(Code.LINK_SET_MISMATCH, service, "OFFER_REVIEW_LINK", Map.of());
        assertCode(Code.LINK_SET_MISMATCH, service, "OFFER_REVIEW_LINK",
                Map.of("review", REVIEW.get("review"), "extra", new SecureLinkReference("offer-service", "extra", "r")));
        assertCode(Code.LINK_SET_MISMATCH, service, "SOME_OTHER_TYPE", REVIEW);
    }

    @Test
    void entryNameMustMatchItsReference() {
        assertCode(Code.INVALID_REFERENCE, service(resolver("offer-service", OFFER_URL)), "OFFER_REVIEW_LINK",
                Map.of("review", new SecureLinkReference("offer-service", "other", "ref")));
    }

    @Test
    void ruleWithoutADeployedResolver_isUnavailable_theProductionStateToday() {
        assertCode(Code.RESOLVER_UNAVAILABLE, service(), "OFFER_REVIEW_LINK", REVIEW);
    }

    @Test
    void resolverForAnUnregisteredName_orTwoWithOneName_failStartup() {
        assertThrows(IllegalStateException.class, () -> service(resolver("random-http", OFFER_URL)));
        assertThrows(IllegalStateException.class,
                () -> service(resolver("offer-service", OFFER_URL), resolver("offer-service", OFFER_URL)));
    }

    // =============================================================== FAILURES

    @Test
    void resolverFailure_isSafe(CapturedOutput output) {
        SecureLinkService throwing = service(new SecureLinkResolver() {
            public String name() { return "offer-service"; }
            public String resolve(String t, String n, String r) {
                throw new IllegalStateException("upstream said " + OFFER_URL);
            }
        });

        SecureLinkException failure = assertThrows(SecureLinkException.class,
                () -> throwing.resolveForTemplate("tenant-a", "OFFER_REVIEW_LINK", REVIEW));

        assertEquals(Code.LINK_NOT_RESOLVED, failure.getCode());
        assertTrue(failure.getMessage().contains("IllegalStateException"));
        assertNoLeak(failure.getMessage(), output.getAll());
    }

    @Test
    void resolverSayingTheLinkIsNotAvailable_staysLinkNotAvailable(CapturedOutput output) {
        SecureLinkService gone = service(throwingResolver(
                new SecureLinkException(Code.LINK_NOT_AVAILABLE, "upstream said " + OFFER_URL)));

        SecureLinkException failure = assertThrows(SecureLinkException.class,
                () -> gone.resolveForTemplate("tenant-a", "OFFER_REVIEW_LINK", REVIEW));

        assertEquals(Code.LINK_NOT_AVAILABLE, failure.getCode());
        assertNoLeak(failure.getMessage(), output.getAll());
    }

    @Test
    void resolverThrowingAnyOtherSecureLinkCode_isNotResolved(CapturedOutput output) {
        SecureLinkService odd = service(throwingResolver(
                new SecureLinkException(Code.RESOLVED_URL_REJECTED, "upstream said " + OFFER_URL)));

        SecureLinkException failure = assertThrows(SecureLinkException.class,
                () -> odd.resolveForTemplate("tenant-a", "OFFER_REVIEW_LINK", REVIEW));

        assertEquals(Code.LINK_NOT_RESOLVED, failure.getCode());
        assertNoLeak(failure.getMessage(), output.getAll());
    }

    private static SecureLinkResolver throwingResolver(RuntimeException failure) {
        return new SecureLinkResolver() {
            public String name() { return "offer-service"; }
            public String resolve(String t, String n, String r) {
                throw failure;
            }
        };
    }

    @Test
    void resolverReturningNothing_isNotResolved() {
        assertCode(Code.LINK_NOT_RESOLVED, service(resolver("offer-service", null)), "OFFER_REVIEW_LINK", REVIEW);
        assertCode(Code.LINK_NOT_RESOLVED, service(resolver("offer-service", " ")), "OFFER_REVIEW_LINK", REVIEW);
    }

    @Test
    void resolvedUrlOutsideThePolicy_isRejected_withoutLeakingIt(CapturedOutput output) {
        for (String url : List.of("http://" + HOST + "/offers/review?token=" + JWT,
                "https://evil.example/offers/review?token=" + JWT, "javascript:alert(1)")) {
            SecureLinkException failure = assertThrows(SecureLinkException.class,
                    () -> service(resolver("offer-service", url)).resolveForTemplate("tenant-a", "OFFER_REVIEW_LINK", REVIEW));
            assertEquals(Code.RESOLVED_URL_REJECTED, failure.getCode());
            assertNoLeak(failure.getMessage(), output.getAll());
        }
    }

    @Test
    void successfulResolution_logsNothingSensitive(CapturedOutput output) {
        service(resolver("offer-service", OFFER_URL)).resolveForTemplate("tenant-a", "OFFER_REVIEW_LINK", REVIEW);

        assertNoLeak(output.getAll());
        assertFalse(output.getAll().contains("offer-7f3c9a2b"));
    }

    // ================================================================= STORED

    @Test
    void storedJson_parsesIntoValidatedReferences() {
        JsonMapper mapper = JsonMapper.builder().build();

        assertEquals(REVIEW, StoredSecureLinks.parse(mapper,
                "{\"review\":{\"linkRef\":\"offer-7f3c9a2b\",\"resolver\":\"offer-service\"}}"));
        assertTrue(StoredSecureLinks.parse(mapper, null).isEmpty());
        for (String tampered : List.of(
                "{\"review\":{\"linkRef\":\"" + JWT + "\",\"resolver\":\"offer-service\"}}",
                "{\"review\":{\"linkRef\":\"r\",\"resolver\":\"offer-service\",\"url\":\"" + OFFER_URL + "\"}}",
                "{\"review\":\"" + OFFER_URL + "\"}", "not json")) {
            assertEquals(Code.INVALID_REFERENCE, assertThrows(SecureLinkException.class,
                    () -> StoredSecureLinks.parse(mapper, tampered)).getCode());
        }
    }

    // ================================================================ helpers

    private static SecureLinkService service(SecureLinkResolver... resolvers) {
        return new SecureLinkService(RULES, List.of(resolvers));
    }

    private static SecureLinkResolver resolver(String name, String url) {
        return new SecureLinkResolver() {
            public String name() { return name; }
            public String resolve(String tenantId, String linkName, String linkRef) { return url; }
        };
    }

    private static void assertCode(Code code, SecureLinkService service, String type, Map<String, SecureLinkReference> links) {
        assertEquals(code, assertThrows(SecureLinkException.class,
                () -> service.resolveForTemplate("tenant-a", type, links)).getCode());
    }

    private static void assertNoLeak(String... texts) {
        for (String text : texts) {
            assertFalse(text.contains("eyJ"), "JWT leaked");
            assertFalse(text.contains("/offers/review?"), "URL leaked");
            assertFalse(text.contains("javascript:"), "URL leaked");
        }
    }
}
