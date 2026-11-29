package com.handigital.talenthiring.notificationservice.template;

import com.handigital.talenthiring.notificationservice.template.TemplateException.Code;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Rendering against an infrastructure-only test template (not a business template). */
@ExtendWith(OutputCaptureExtension.class)
class TemplateRendererTest {

    private static final TemplateDefinition TEMPLATE = new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en",
            true, true, Set.of("name", "reference"),
            "Hello {{name}}",
            "Hi {{name}},\nyour reference is {{reference}}.",
            "<p>Hi <strong>{{name}}</strong>, ref <span title=\"{{reference}}\">{{reference}}</span></p>");

    private final TemplateRenderer renderer = new TemplateRenderer();

    // ================================================================ BASICS

    @Test
    void rendersSubjectTextAndHtml() {
        RenderedContent content = renderer.render(TEMPLATE, Map.of("name", "Asha", "reference", "R-42"));

        assertEquals("Hello Asha", content.subject());
        assertEquals("Hi Asha,\nyour reference is R-42.", content.textBody());
        assertEquals("<p>Hi <strong>Asha</strong>, ref <span title=\"R-42\">R-42</span></p>", content.htmlBody());
    }

    @Test
    void textOnlyTemplate_rendersNullHtml() {
        TemplateDefinition textOnly = new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", true, true,
                Set.of("name"), "Hi {{name}}", "Body {{name}}", null);

        RenderedContent content = renderer.render(textOnly, Map.of("name", "Asha"));

        assertEquals("Body Asha", content.textBody());
        assertNull(content.htmlBody());
    }

    @Test
    void numbersAndBooleans_renderInPlainForm() {
        TemplateDefinition template = new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", true, true,
                Set.of("a", "b", "c", "d"), "S", "{{a}} {{b}} {{c}} {{d}}", null);

        assertEquals("2 1.5 true 100", renderer.render(template,
                Map.of("a", 2, "b", 1.50, "c", true, "d", new BigDecimal("1E+2"))).textBody());
    }

    // ============================================================= ESCAPING

    @Test
    void htmlBody_escapesValues_textAndSubjectDoNot() {
        String hostile = "<script>alert(1)</script>\" onmouseover=\"x' & `y`";

        RenderedContent content = renderer.render(TEMPLATE, Map.of("name", "A&B", "reference", hostile));

        assertFalse(content.htmlBody().contains("<script>"));
        assertFalse(content.htmlBody().contains("\" onmouseover"));
        assertTrue(content.htmlBody().contains(
                "&lt;script&gt;alert(1)&lt;/script&gt;&quot; onmouseover&#61;&quot;x&#39; &amp; &#96;y&#96;"));
        assertTrue(content.htmlBody().contains("<strong>A&amp;B</strong>"));
        assertTrue(content.textBody().contains(hostile), "plain text is not HTML");
        assertEquals("Hello A&B", content.subject());
    }

    @Test
    void valuesAreNeverReinterpreted_singlePass() {
        RenderedContent content = renderer.render(TEMPLATE, Map.of("name", "{{reference}}", "reference", "${x} #{y}"));

        assertEquals("Hello {{reference}}", content.subject());
        assertTrue(content.textBody().contains("your reference is ${x} #{y}."));
    }

    // ============================================================ VARIABLES

    @Test
    void missingVariable_isRejected() {
        TemplateException failure = assertThrows(TemplateException.class,
                () -> renderer.render(TEMPLATE, Map.of("name", "Asha")));

        assertEquals(Code.MISSING_VARIABLE, failure.getCode());
        assertTrue(failure.getMessage().contains("'reference'"));
    }

    @Test
    void nullValue_countsAsMissing() {
        Map<String, Object> values = new HashMap<>();
        values.put("name", "Asha");
        values.put("reference", null);

        assertEquals(Code.MISSING_VARIABLE,
                assertThrows(TemplateException.class, () -> renderer.render(TEMPLATE, values)).getCode());
    }

    @Test
    void unknownVariable_isRejected() {
        TemplateException failure = assertThrows(TemplateException.class,
                () -> renderer.render(TEMPLATE, Map.of("name", "Asha", "reference", "R", "extra", "x")));

        assertEquals(Code.UNKNOWN_VARIABLE, failure.getCode());
        assertTrue(failure.getMessage().contains("'extra'"));
    }

    @Test
    void malformedUnknownVariableName_isNotEchoed() {
        TemplateException failure = assertThrows(TemplateException.class,
                () -> renderer.render(TEMPLATE, Map.of("name", "A", "reference", "R", "<script>", "x")));

        assertEquals(Code.UNKNOWN_VARIABLE, failure.getCode());
        assertFalse(failure.getMessage().contains("<script>"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"line\nbreak", "carriage\rreturn"})
    void lineBreakInASubjectVariable_isRejected(String value) {
        assertEquals(Code.INVALID_VARIABLE_VALUE, assertThrows(TemplateException.class,
                () -> renderer.render(TEMPLATE, Map.of("name", value, "reference", "R"))).getCode());
    }

    @Test
    void lineBreakInABodyOnlyVariable_isFine() {
        assertTrue(renderer.render(TEMPLATE, Map.of("name", "Asha", "reference", "line1\nline2"))
                .textBody().contains("line1\nline2"));
    }

    @Test
    void jwtLikeValue_isRejected() {
        String jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2lnbmF0dXJl";

        TemplateException failure = assertThrows(TemplateException.class,
                () -> renderer.render(TEMPLATE, Map.of("name", "Asha", "reference", jwt)));

        assertEquals(Code.INVALID_VARIABLE_VALUE, failure.getCode());
        assertFalse(failure.getMessage().contains(jwt));
    }

    @Test
    void nonScalarValue_isRejected() {
        assertEquals(Code.INVALID_VARIABLE_VALUE, assertThrows(TemplateException.class,
                () -> renderer.render(TEMPLATE, Map.of("name", List.of("a"), "reference", "R"))).getCode());
        assertEquals(Code.INVALID_VARIABLE_VALUE, assertThrows(TemplateException.class,
                () -> renderer.render(TEMPLATE, Map.of("name", Double.NaN, "reference", "R"))).getCode());
    }

    // ======================================================== CONFIDENTIALITY

    @Test
    void errorsNeverContainTemplateSourceOrValues() {
        TemplateException failure = assertThrows(TemplateException.class,
                () -> renderer.render(TEMPLATE, Map.of("name", "secret-value-xyz", "reference", "line\nx",
                        "unknownExtra", "another-secret")));

        for (String leaked : List.of("secret-value-xyz", "another-secret", "Hello", "your reference", "<strong>")) {
            assertFalse(failure.getMessage().contains(leaked), failure.getMessage());
        }
    }

    @Test
    void renderingLogsNothing_andToStringIsRedacted(CapturedOutput output) {
        RenderedContent content = renderer.render(TEMPLATE, Map.of("name", "Rendered-Secret", "reference", "R-9"));

        assertFalse(output.getAll().contains("Rendered-Secret"));
        assertFalse(output.getAll().contains("Hello"));
        assertFalse(content.toString().contains("Rendered-Secret"));
        assertFalse(TEMPLATE.toString().contains("Hello"));
        assertFalse(TEMPLATE.toString().contains("<strong>"));
    }
}
