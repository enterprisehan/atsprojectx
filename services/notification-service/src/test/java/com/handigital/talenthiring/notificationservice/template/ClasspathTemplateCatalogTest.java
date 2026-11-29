package com.handigital.talenthiring.notificationservice.template;

import com.handigital.talenthiring.notificationservice.template.TemplateException.Code;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Loading the infrastructure-only fixtures in src/test/resources/template-fixtures
 * — a test location, never the production one — and resolving/rendering them
 * end to end.
 */
@ExtendWith(OutputCaptureExtension.class)
class ClasspathTemplateCatalogTest {

    private static final String FIXTURES = "classpath*:template-fixtures/";

    @Test
    void validFixtures_load_andResolveAndRenderEndToEnd() {
        ClasspathTemplateCatalog catalog = new ClasspathTemplateCatalog(FIXTURES + "valid/*.json");
        TemplateResolver resolver = new TemplateResolver(catalog, "en");
        TemplateRenderer renderer = new TemplateRenderer();

        assertEquals(5, catalog.size());
        assertEquals(3, catalog.find(null, "INFRA_TEST_TEMPLATE", "en").size());

        RenderedContent platform = renderer.render(resolver.resolve(null, "INFRA_TEST_TEMPLATE", "en", null),
                Map.of("name", "Asha", "reference", "R-1"));
        assertEquals("Hello Asha", platform.subject());
        assertEquals("Hi Asha,\nyour reference is R-1.", platform.textBody());
        assertTrue(platform.htmlBody().contains("<strong>Asha</strong>"));

        assertEquals("Tenant A: Asha", renderer.render(resolver.resolve("tenant-a", "INFRA_TEST_TEMPLATE", "en", null),
                Map.of("name", "Asha", "reference", "R-1")).subject());
        assertEquals("Namaste Asha", renderer.render(resolver.resolve(null, "INFRA_TEST_TEMPLATE", "en-IN", null),
                Map.of("name", "Asha", "reference", "R-1")).subject());
        assertEquals("v2 Hello Asha", renderer.render(resolver.resolve(null, "INFRA_TEST_TEMPLATE", "en", 2),
                Map.of("name", "Asha", "reference", "R-1")).subject());
        assertEquals(Code.TEMPLATE_INACTIVE, assertThrows(TemplateException.class,
                () -> resolver.resolve(null, "INFRA_TEST_TEMPLATE", "en", 3)).getCode());
    }

    @Test
    void emptyLocation_isAnEmptyCatalog() {
        ClasspathTemplateCatalog catalog = new ClasspathTemplateCatalog("classpath*:no-such-template-dir/**/*.json");

        assertEquals(0, catalog.size());
        assertTrue(catalog.find(null, "INFRA_TEST_TEMPLATE", "en").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate", "two-defaults", "unknown-property", "malformed", "forbidden-expression",
            "inactive-default"})
    void invalidFixtures_failLoading_withoutQuotingTheirContent(String directory, CapturedOutput output) {
        TemplateException failure = assertThrows(TemplateException.class,
                () -> new ClasspathTemplateCatalog(FIXTURES + directory + "/*.json"));

        assertEquals(Code.INVALID_TEMPLATE, failure.getCode());
        assertFalse(failure.getMessage().contains("SECRET_SOURCE_MARKER"), failure.getMessage());
        assertFalse(failure.getMessage().contains("Runtime"), failure.getMessage());
        assertFalse(failure.getMessage().contains("Hello {{name}}"), failure.getMessage());
        assertFalse(output.getAll().contains("SECRET_SOURCE_MARKER"));
    }

    @Test
    void loadingLogsOnlyACount(CapturedOutput output) {
        new ClasspathTemplateCatalog(FIXTURES + "valid/*.json");

        assertTrue(output.getAll().contains("Loaded 5 notification template(s)"));
        assertFalse(output.getAll().contains("Hello {{name}}"));
        assertFalse(output.getAll().contains("Tenant A"));
    }
}
