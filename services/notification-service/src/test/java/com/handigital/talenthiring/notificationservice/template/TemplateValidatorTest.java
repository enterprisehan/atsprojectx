package com.handigital.talenthiring.notificationservice.template;

import com.handigital.talenthiring.notificationservice.template.TemplateException.Code;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Load-time rules: anything that is not literal text plus {{name}}
 * placeholders, and anything active or credential-like, never becomes a
 * usable template. Errors never quote the offending source.
 */
class TemplateValidatorTest {

    @Test
    void validTemplate_passes() {
        assertDoesNotThrow(() -> TemplateValidator.validate(template("Hi {{name}}", "Body {{name}}", "<p>{{name}}</p>")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "${name}",                                   // EL / Spring property placeholders
            "#{T(java.lang.Runtime).getRuntime().exec('x')}",  // SpEL
            "*{name}", "@{/x}", "~{fragment}",           // Thymeleaf
            "<% out.println(1) %>",                      // JSP / ERB
            "{% if x %}y{% endif %}",                    // Jinja / Twig
            "{{{name}}}"                                 // Mustache unescaped
    })
    void expressionSyntax_isRejected(String expression) {
        assertInvalid(template("Hi " + expression, "Body", null), expression);
        assertInvalid(template("Hi", "Body " + expression, null), expression);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{{name.getClass()}}", "{{name()}}", "{{user.name}}", "{{ name }}", "{{#each x}}", "{{/x}}",
            "{{name|upper}}", "{{1+1}}", "{{name", "name}}", "{{}}", "{{_x}}"
    })
    void anythingButASimplePlaceholder_isRejected(String placeholder) {
        assertInvalid(template("Hi", "Body " + placeholder, null), placeholder);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<script>alert(1)</script>", "<SCRIPT src=x>", "<img src=x onerror=alert(1)>", "<a href=\"javascript:x\">",
            "<iframe src=x>", "<object>", "<embed>", "<form>", "<meta http-equiv=refresh>", "<base href=x>",
            "<link rel=stylesheet>", "<style>p{}</style>", "<a href=\"vbscript:x\">", "<iframe srcdoc=x>",
            "<a href=\"data:text/html,x\">"
    })
    void activeHtml_isRejected(String html) {
        assertInvalid(template("Hi", "Body", "<p>ok</p>" + html), html);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://app.example.com/offers/review", "http://x.example", "ftp://files.example",
            "see ?token=abc", "see &jti=abc", "Bearer abc.def.ghi", "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ4In0.sig"
    })
    void urlsTokensAndCredentials_areRejectedInEveryPart(String literal) {
        assertInvalid(template("Hi " + literal, "Body", null), literal);
        assertInvalid(template("Hi", "Body " + literal, null), literal);
        assertInvalid(template("Hi", "Body", "<p>" + literal + "</p>"), literal);
    }

    @Test
    void placeholdersMustMatchTheDeclaredVariables_exactly() {
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", true, true, Set.of("name"),
                "Hi {{name}}", "Body {{other}}", null), "other");
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", true, true, Set.of("name", "unused"),
                "Hi {{name}}", "Body", null), "unused-only-declared");
    }

    @Test
    void structuralRules() {
        assertInvalid(new TemplateDefinition(null, "lower_case", 1, "en", true, true, Set.of(), "S", "B", null), "key");
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 0, "en", true, true, Set.of(), "S", "B", null), "version");
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "english", true, true, Set.of(), "S", "B", null), "locale");
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en-in", true, true, Set.of(), "S", "B", null), "un-normalized");
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", false, true, Set.of(), "S", "B", null), "inactive default");
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", true, true, Set.of(), " ", "B", null), "blank subject");
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", true, true, Set.of(), "S", "", null), "blank body");
        assertInvalid(new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", true, true, Set.of(), "S\nBcc: x", "B", null), "subject line break");
        assertInvalid(new TemplateDefinition("has space", "INFRA_TEST_TEMPLATE", 1, "en", true, true, Set.of(), "S", "B", null), "tenant");
    }

    @Test
    void validationErrors_nameTheTemplate_butNeverQuoteItsSource() {
        TemplateException failure = assertThrows(TemplateException.class, () -> TemplateValidator.validate(
                template("SOURCE_MARKER ${T(java.lang.Runtime)}", "Body", null)));

        assertEquals(Code.INVALID_TEMPLATE, failure.getCode());
        assertTrue(failure.getMessage().contains("INFRA_TEST_TEMPLATE v1 (en)"));
        assertFalse(failure.getMessage().contains("SOURCE_MARKER"));
        assertFalse(failure.getMessage().contains("Runtime"));
    }

    private static TemplateDefinition template(String subject, String text, String html) {
        Set<String> names = new java.util.HashSet<>();
        for (String part : new String[]{subject, text, html}) {
            if (part != null) {
                var matcher = TemplateSyntax.PLACEHOLDER.matcher(part);
                while (matcher.find()) {
                    names.add(matcher.group(1));
                }
            }
        }
        return new TemplateDefinition(null, "INFRA_TEST_TEMPLATE", 1, "en", true, true, names, subject, text, html);
    }

    private static void assertInvalid(TemplateDefinition template, String label) {
        TemplateException failure = assertThrows(TemplateException.class, () -> TemplateValidator.validate(template),
                "should reject: " + label);
        assertEquals(Code.INVALID_TEMPLATE, failure.getCode(), label);
    }
}
