package com.handigital.talenthiring.notificationservice.template;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Load-time rules for one TemplateDefinition. A template that breaks any rule
 * never enters a catalog, so a bad template fails startup rather than a
 * delivery. Error messages name the template and the rule, never its text.
 */
final class TemplateValidator {

    static final Pattern KEY = Pattern.compile("[A-Z][A-Z0-9_]{0,99}");
    static final Pattern TENANT = Pattern.compile("[^\\s]{1,100}");
    static final Pattern LOCALE_TAG = Pattern.compile("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*");
    static final int MAX_VERSION = 100_000;
    static final int MAX_PART_LENGTH = 100_000;

    private TemplateValidator() {
    }

    static void validate(TemplateDefinition template) {
        String name = template.key() == null ? "template" : template.describe();
        if (template.key() == null || !KEY.matcher(template.key()).matches()) {
            throw TemplateSyntax.invalid(name, "key must match [A-Z][A-Z0-9_]{0,99}");
        }
        if (template.tenantId() != null && !TENANT.matcher(template.tenantId()).matches()) {
            throw TemplateSyntax.invalid(name, "tenantId must be 1-100 non-whitespace characters");
        }
        if (template.version() < 1 || template.version() > MAX_VERSION) {
            throw TemplateSyntax.invalid(name, "version must be between 1 and " + MAX_VERSION);
        }
        if (template.locale() == null || !template.locale().equals(normalizeLocale(template.locale()))) {
            throw TemplateSyntax.invalid(name, "locale must be a normalized BCP 47 language tag, e.g. en or en-IN");
        }
        if (template.defaultVersion() && !template.active()) {
            throw TemplateSyntax.invalid(name, "a default version must be active");
        }

        requireText(template.subject(), "subject", name);
        requireText(template.textBody(), "textBody", name);
        if (template.htmlBody() != null) {
            requireText(template.htmlBody(), "htmlBody", name);
        }
        if (template.subject().indexOf('\r') >= 0 || template.subject().indexOf('\n') >= 0) {
            throw TemplateSyntax.invalid(name, "subject must be a single line");
        }

        Set<String> used = new HashSet<>();
        used.addAll(checkedPart(template.subject(), "subject", name));
        used.addAll(checkedPart(template.textBody(), "textBody", name));
        if (template.htmlBody() != null) {
            used.addAll(checkedPart(template.htmlBody(), "htmlBody", name));
            if (TemplateSyntax.ACTIVE_HTML.matcher(template.htmlBody()).find()) {
                throw TemplateSyntax.invalid(name, "htmlBody contains scripts, event handlers or other active content");
            }
        }

        for (String variable : template.variables()) {
            if (!TemplateSyntax.NAME.matcher(variable).matches()) {
                throw TemplateSyntax.invalid(name, "declared variable names must match [A-Za-z][A-Za-z0-9_]{0,99}");
            }
        }
        for (String variable : used) {
            if (!template.variables().contains(variable)) {
                throw TemplateSyntax.invalid(name, "placeholder '" + variable + "' is not declared in variables");
            }
        }
        for (String variable : template.variables()) {
            if (!used.contains(variable)) {
                throw TemplateSyntax.invalid(name, "declared variable '" + variable + "' is never used");
            }
        }
    }

    /** The canonical form of a BCP 47 tag ("en-in" → "en-IN"), or null when it is not one. */
    static String normalizeLocale(String tag) {
        if (tag == null || !LOCALE_TAG.matcher(tag).matches()) {
            return null;
        }
        Locale locale = Locale.forLanguageTag(tag);
        return locale.getLanguage().isEmpty() ? null : locale.toLanguageTag();
    }

    private static Set<String> checkedPart(String text, String part, String name) {
        if (TemplateSyntax.CREDENTIAL_OR_URL.matcher(text).find()) {
            throw TemplateSyntax.invalid(name, part + " contains a URL, token or credential; links must be variables");
        }
        return TemplateSyntax.placeholders(text, part, name);
    }

    private static void requireText(String text, String part, String name) {
        if (text == null || text.isBlank()) {
            throw TemplateSyntax.invalid(name, part + " is required");
        }
        if (text.length() > MAX_PART_LENGTH) {
            throw TemplateSyntax.invalid(name, part + " must be at most " + MAX_PART_LENGTH + " characters");
        }
    }
}
