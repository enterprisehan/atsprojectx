package com.handigital.talenthiring.notificationservice.template;

import com.handigital.talenthiring.notificationservice.template.TemplateException.Code;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The resolution algorithm, against an in-memory catalog of infrastructure-only templates. */
class TemplateResolverTest {

    private static final String KEY = "INFRA_TEST_TEMPLATE";

    private static final List<TemplateDefinition> TEMPLATES = List.of(
            template(null, 1, "en", true, true, "platform en v1"),
            template(null, 2, "en", true, false, "platform en v2"),
            template(null, 3, "en", false, false, "platform en v3 inactive"),
            template(null, 1, "en-IN", true, true, "platform en-IN v1"),
            template(null, 1, "hi", true, true, "platform hi v1"),
            template("tenant-a", 1, "en", true, true, "tenant-a en v1"),
            template("tenant-a", 7, "en", true, false, "tenant-a en v7"),
            template("tenant-b", 1, "en", true, false, "tenant-b en v1 (no default)"),
            template("tenant-c", 2, "en", false, false, "tenant-c en v2 inactive"));

    private final TemplateResolver resolver = new TemplateResolver(
            (tenantId, key, locale) -> TEMPLATES.stream()
                    .filter(t -> Objects.equals(t.tenantId(), tenantId) && t.key().equals(key) && t.locale().equals(locale))
                    .toList(),
            "en");

    // ================================================================ DEFAULT

    @Test
    void platformDefault_forTheExactLocale() {
        assertResolved("platform en v1", resolver.resolve(null, KEY, "en", null));
        assertResolved("platform hi v1", resolver.resolve(null, KEY, "hi", null));
    }

    @Test
    void tenantOverride_winsOverThePlatform() {
        assertResolved("tenant-a en v1", resolver.resolve("tenant-a", KEY, "en", null));
    }

    @Test
    void tenantWithoutAnOverride_fallsBackToThePlatform() {
        assertResolved("platform en v1", resolver.resolve("tenant-z", KEY, "en", null));
    }

    @Test
    void tenantSlotWithoutADefault_isSkipped_notGuessed() {
        assertResolved("platform en v1", resolver.resolve("tenant-b", KEY, "en", null));
    }

    @Test
    void tenantOverride_isTriedAcrossTheWholeLocaleChain_beforeThePlatform() {
        // tenant-a has en only; platform has en-IN — the tenant's en wins (documented order).
        assertResolved("tenant-a en v1", resolver.resolve("tenant-a", KEY, "en-IN", null));
    }

    // ================================================================= LOCALE

    @Test
    void localeChain_isExactThenLanguageThenDefault() {
        assertEquals(List.of("en-IN", "en"), resolver.localeChain("en-IN"));
        assertEquals(List.of("hi-IN", "hi", "en"), resolver.localeChain("hi-IN"));
        assertEquals(List.of("en"), resolver.localeChain(null));
    }

    @Test
    void locale_resolvesMostSpecificFirst_thenFallsBack() {
        assertResolved("platform en-IN v1", resolver.resolve(null, KEY, "en-IN", null));
        assertResolved("platform en-IN v1", resolver.resolve(null, KEY, "en-in", null));
        assertResolved("platform hi v1", resolver.resolve(null, KEY, "hi-IN", null));
        assertResolved("platform en v1", resolver.resolve(null, KEY, "fr", null));
        assertResolved("platform en v1", resolver.resolve(null, KEY, null, null));
    }

    @Test
    void malformedLocaleOrKey_isAnInvalidRequest() {
        assertEquals(Code.INVALID_REQUEST, code(() -> resolver.resolve(null, KEY, "not a locale", null)));
        assertEquals(Code.INVALID_REQUEST, code(() -> resolver.resolve(null, "bad key", "en", null)));
        assertEquals(Code.INVALID_REQUEST, code(() -> resolver.resolve(null, KEY, "en", 0)));
    }

    // ================================================================ VERSION

    @Test
    void explicitVersion_resolvesExactlyThatVersion() {
        assertResolved("platform en v2", resolver.resolve(null, KEY, "en", 2));
        assertResolved("tenant-a en v7", resolver.resolve("tenant-a", KEY, "en", 7));
        assertResolved("platform en v2", resolver.resolve("tenant-a", KEY, "en", 2));
    }

    @Test
    void explicitVersion_neverFallsBackToAnotherVersion() {
        TemplateException failure = assertThrows(TemplateException.class, () -> resolver.resolve(null, KEY, "en", 9));

        assertEquals(Code.TEMPLATE_NOT_FOUND, failure.getCode());
        assertTrue(failure.getMessage().contains("v9"));
    }

    @Test
    void explicitlyRequestedInactiveVersion_isRefused_notReplaced() {
        assertEquals(Code.TEMPLATE_INACTIVE, code(() -> resolver.resolve(null, KEY, "en", 3)));
        // tenant-c's own inactive v2 is refused even though the platform has an active v2.
        assertEquals(Code.TEMPLATE_INACTIVE, code(() -> resolver.resolve("tenant-c", KEY, "en", 2)));
    }

    @Test
    void inactiveVersions_areNeverChosenAsTheDefault() {
        assertEquals(1, resolver.resolve(null, KEY, "en", null).version());
    }

    @Test
    void unknownKey_isNotFound() {
        assertEquals(Code.TEMPLATE_NOT_FOUND, code(() -> resolver.resolve("tenant-a", "INFRA_UNKNOWN", "en", null)));
    }

    @Test
    void invalidDefaultLocaleConfiguration_failsFast() {
        assertThrows(IllegalStateException.class, () -> new TemplateResolver((t, k, l) -> List.of(), "not valid"));
    }

    // ================================================================ helpers

    private static TemplateDefinition template(String tenantId, int version, String locale, boolean active,
                                               boolean defaultVersion, String label) {
        return new TemplateDefinition(tenantId, KEY, version, locale, active, defaultVersion, Set.of(),
                label, label, null);
    }

    private static void assertResolved(String label, TemplateDefinition resolved) {
        assertEquals(label, resolved.subject());
        assertTrue(resolved.active());
    }

    private static Code code(org.junit.jupiter.api.function.Executable call) {
        return assertThrows(TemplateException.class, call).getCode();
    }
}
