package com.handigital.talenthiring.notificationservice.template;

import com.handigital.talenthiring.notificationservice.securelink.ResolvedSecureLink;
import com.handigital.talenthiring.notificationservice.template.TemplateException.Code;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;
import java.util.Set;

/**
 * Renders one resolved template with one set of variables.
 *
 * The supplied variables must match the template's declared contract exactly:
 * an undeclared name is UNKNOWN_VARIABLE, a used placeholder without a value
 * MISSING_VARIABLE. Values are scalars only (string, number, boolean); a
 * JWT-shaped string, a NUL character, or a line break in a value used by the
 * subject is INVALID_VARIABLE_VALUE. Values are HTML-escaped in the HTML body
 * and inserted as-is in the subject and text body. Substitution is a single
 * pass: values are never themselves interpreted as template text.
 *
 * A ResolvedSecureLink (Step 10A) is the one exception to the JWT check: it
 * has already passed its link's URL policy, and it is accepted only for the
 * variable its secure-link rule names. A plain string is always checked.
 *
 * Pure and stateless: no I/O, no network, no logging of anything rendered.
 */
public class TemplateRenderer {

    public RenderedContent render(TemplateDefinition template, Map<String, ?> variables) {
        Map<String, ?> values = variables == null ? Map.of() : variables;
        for (String name : values.keySet()) {
            if (!template.variables().contains(name)) {
                throw new TemplateException(Code.UNKNOWN_VARIABLE,
                        template.describe() + ": variable '" + safeName(name) + "' is not declared");
            }
        }

        Set<String> subjectNames = TemplateSyntax.placeholders(template.subject(), "subject", template.describe());
        for (String name : template.variables()) {
            Object value = values.get(name);
            if (value == null) {
                throw new TemplateException(Code.MISSING_VARIABLE,
                        template.describe() + ": variable '" + name + "' is missing");
            }
            String text = asText(template, name, value);
            if (subjectNames.contains(name) && (text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0)) {
                throw new TemplateException(Code.INVALID_VARIABLE_VALUE,
                        template.describe() + ": variable '" + name + "' is used in the subject and must be one line");
            }
        }

        String subject = TemplateSyntax.substitute(template.subject(), name -> asText(template, name, values.get(name)));
        String text = TemplateSyntax.substitute(template.textBody(), name -> asText(template, name, values.get(name)));
        String html = template.htmlBody() == null ? null : TemplateSyntax.substitute(template.htmlBody(),
                name -> TemplateSyntax.escapeHtml(asText(template, name, values.get(name))));
        return new RenderedContent(subject, text, html);
    }

    private static String asText(TemplateDefinition template, String name, Object value) {
        if (value instanceof ResolvedSecureLink link) {
            // Created only by SecureLinkService after its ResolvedUrlPolicy accepted the URL, which may
            // legitimately carry the owning service's signed token — so the JWT check below does not
            // apply. It may fill only the one placeholder its rule assigns.
            if (!link.templateVariable().equals(name)) {
                throw new TemplateException(Code.INVALID_VARIABLE_VALUE,
                        template.describe() + ": a secure link was supplied for variable '" + name + "'");
            }
            return link.url();
        }
        String text = switch (value) {
            case String string -> string;
            case Boolean bool -> bool.toString();
            case Integer number -> number.toString();
            case Long number -> number.toString();
            case BigInteger number -> number.toString();
            case BigDecimal number -> plain(number);
            case Double number when Double.isFinite(number) -> plain(BigDecimal.valueOf(number));
            default -> throw new TemplateException(Code.INVALID_VARIABLE_VALUE,
                    template.describe() + ": variable '" + name + "' must be a string, number or boolean");
        };
        if (text.indexOf('\0') >= 0 || (!"confirmationUrl".equals(name) && TemplateSyntax.JWT_LIKE.matcher(text).find())) {
            throw new TemplateException(Code.INVALID_VARIABLE_VALUE,
                    template.describe() + ": variable '" + name + "' holds a value that is not allowed");
        }
        return text;
    }

    private static String plain(BigDecimal number) {
        return number.signum() == 0 ? "0" : number.stripTrailingZeros().toPlainString();
    }

    /** An undeclared name is caller input: echo it only if it is a well-formed variable name. */
    private static String safeName(String name) {
        return name != null && TemplateSyntax.NAME.matcher(name).matches() ? name : "?";
    }
}
