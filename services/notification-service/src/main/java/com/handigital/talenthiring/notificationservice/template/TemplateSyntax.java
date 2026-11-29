package com.handigital.talenthiring.notificationservice.template;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The whole template language: literal text and {{name}} placeholders. No
 * expressions, conditionals, loops, filters, paths, method calls or escapes —
 * nothing in a template can execute. Substitution is a single pass, so a
 * value that itself contains "{{x}}" is output literally, never expanded.
 */
final class TemplateSyntax {

    static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,99}");
    static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([A-Za-z][A-Za-z0-9_]{0,99})}}");

    /** Expression syntaxes of common template/expression engines — never allowed, even as literal text. */
    static final List<String> FORBIDDEN_TOKENS = List.of("${", "#{", "*{", "@{", "~{", "<%", "%>", "{%", "%}", "{{{", "}}}");

    /** Executable or active HTML: rejected in the HTML part. */
    static final Pattern ACTIVE_HTML = Pattern.compile(
            "<\\s*/?\\s*(script|iframe|object|embed|applet|form|base|meta|link|style)\\b"
                    + "|\\son[a-z]+\\s*="
                    + "|javascript\\s*:|vbscript\\s*:|data\\s*:\\s*text/html|srcdoc\\s*=",
            Pattern.CASE_INSENSITIVE);

    /** Credentials and links never belong in template text: links arrive later as resolved values. */
    static final Pattern CREDENTIAL_OR_URL = Pattern.compile(
            "eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}"
                    + "|[?&](token|access_token|jwt|jti|code|signature)="
                    + "|\\bbearer\\s+[A-Za-z0-9._-]+"
                    + "|\\b(https?|ftp)://",
            Pattern.CASE_INSENSITIVE);

    /** A JWT-shaped value: three base64url segments, the first a JSON header. */
    static final Pattern JWT_LIKE = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");

    private TemplateSyntax() {
    }

    /** Placeholder names used by one template part; throws on any syntax the language does not have. */
    static Set<String> placeholders(String text, String part, String template) {
        for (String token : FORBIDDEN_TOKENS) {
            if (text.contains(token)) {
                throw invalid(template, part + " contains unsupported expression syntax");
            }
        }
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(text);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        String withoutPlaceholders = PLACEHOLDER.matcher(text).replaceAll("");
        if (withoutPlaceholders.contains("{{") || withoutPlaceholders.contains("}}")) {
            throw invalid(template, part + " contains a malformed placeholder; only {{name}} is supported");
        }
        return names;
    }

    /** Single-pass substitution; every name has already been checked to have a value. */
    static String substitute(String text, Function<String, String> value) {
        Matcher matcher = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder(text.length() + 64);
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(value.apply(matcher.group(1))));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** HTML text and attribute-value escaping for substituted values. */
    static String escapeHtml(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                case '`' -> out.append("&#96;");
                case '=' -> out.append("&#61;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    static String lower(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    static TemplateException invalid(String template, String reason) {
        return new TemplateException(TemplateException.Code.INVALID_TEMPLATE, template + ": " + reason);
    }
}
