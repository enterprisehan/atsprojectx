package com.handigital.talenthiring.apigateway.logging;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server-side sanitization and length-clamping engine according to Section 2.2b and Scenario 5.
 * Redacts sensitive credentials, tokens, keys, URLs, cookies, CSRF tokens, and PII, and bounds field lengths.
 */
public final class FrontendLogSanitizer {

    private static final int MAX_MESSAGE_LEN = 1024;
    private static final int MAX_STACK_TRACE_LEN = 4096;
    private static final int MAX_COMPONENT_STACK_LEN = 2048;
    private static final int MAX_URL_LEN = 512;
    private static final int MAX_BROWSER_INFO_LEN = 256;
    private static final int MAX_CORRELATION_ID_LEN = 64;

    private static final Pattern CORRELATION_ID_PATTERN =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$");

    private static final Pattern LEVEL_PATTERN =
            Pattern.compile("^(INFO|WARN|ERROR|DEBUG|TRACE)$");

    // Redaction patterns (Comprehensive 10-category alignment with Scenario 5)
    private static final Pattern PRIVATE_KEY_PATTERN =
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----([\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----)?");

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/-]+={0,2}");

    private static final Pattern JWT_PATTERN =
            Pattern.compile("(?i)ey[A-Za-z0-9_-]{10,}\\.ey[A-Za-z0-9_-]{10,}\\.?[A-Za-z0-9_-]*");

    private static final Pattern PASSWORD_PATTERN =
            Pattern.compile("(?i)(password|passwd|pwd|client_secret)\\s*[:=]\\s*[\"']?[^\"'\\s&,;]+[\"']?");

    private static final Pattern API_KEY_PATTERN =
            Pattern.compile("(?i)(apiKey|api_key|api-key)\\s*[:=]\\s*[\"']?[^\"'\\s&,;]+[\"']?");

    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("(?i)(access_token|refreshToken|refresh_token|token|secret)\\s*[:=]\\s*[\"']?[^\"'\\s&,;]+[\"']?");

    // Explicit Set-Cookie header handler: Set-Cookie: NAME=VALUE; Path=...
    private static final Pattern SET_COOKIE_HEADER_PATTERN =
            Pattern.compile("(?i)\\bSet-Cookie:\\s*([A-Za-z0-9_.-]+)=([^;\\s\\r\\n]*)");

    // Explicit Cookie header handler: Cookie: k1=v1; k2=v2; ...
    private static final Pattern COOKIE_HEADER_PATTERN =
            Pattern.compile("(?i)\\bCookie:\\s*([A-Za-z0-9_.-]+=[^;\\s\\r\\n]+(?:\\s*;\\s*[A-Za-z0-9_.-]+=[^;\\s\\r\\n]+)*)");

    // Standalone session/cookie parameter handler: JSESSIONID=val, sessionid=val, session_id=val
    private static final Pattern STANDALONE_COOKIE_PATTERN =
            Pattern.compile("(?i)\\b(JSESSIONID|sessionid|session_id)\\s*[:=]\\s*[\"']?[^\"'\\s&,;]+[\"']?");

    private static final Pattern CSRF_PATTERN =
            Pattern.compile("(?i)(XSRF-TOKEN|_csrf|csrf_token|X-CSRF-Token)\\s*[:=]\\s*[\"']?[^\"'\\s&,;]+[\"']?");

    private static final Pattern SENSITIVE_URL_PARAM_PATTERN =
            Pattern.compile("(?i)[?&](token|access_token|refreshToken|refresh_token|password|auth|secret)=[^&\\s]+");

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private static final Pattern PHONE_PATTERN =
            Pattern.compile("(?:\\+?\\d{1,3}[-.\\s]?)?\\(?\\d{3}\\)?[-.\\s]?\\d{3}[-.\\s]?\\d{4}");

    private static final Pattern PII_PATTERN =
            Pattern.compile("(?i)(ssn|social_security|passport_number|national_id|date_of_birth|dob)\\s*[:=]\\s*[\"']?[^\"'\\s&,;]+[\"']?");

    private FrontendLogSanitizer() {
    }

    public static FrontendLogEvent sanitize(FrontendLogEvent event) {
        if (event == null) {
            return null;
        }

        // Canonical serviceName
        event.setServiceName("talent-hiring-frontend");

        // Canonical level
        String level = event.getLevel();
        if (level == null || !LEVEL_PATTERN.matcher(level.trim()).matches()) {
            event.setLevel("ERROR");
        } else {
            event.setLevel(level.trim().toUpperCase());
        }

        // CorrelationId validation
        String cid = event.getCorrelationId();
        if (cid != null && (cid.length() > MAX_CORRELATION_ID_LEN || !CORRELATION_ID_PATTERN.matcher(cid).matches())) {
            event.setCorrelationId(null);
        }

        // Redact and clamp message
        event.setMessage(sanitizeText(event.getMessage(), MAX_MESSAGE_LEN));

        // Redact and clamp stackTrace
        event.setStackTrace(sanitizeText(event.getStackTrace(), MAX_STACK_TRACE_LEN));

        // Redact and clamp componentStack
        event.setComponentStack(sanitizeText(event.getComponentStack(), MAX_COMPONENT_STACK_LEN));

        // Redact and clamp pageUrl
        event.setPageUrl(sanitizeText(event.getPageUrl(), MAX_URL_LEN));

        // Redact and clamp apiEndpoint
        event.setApiEndpoint(sanitizeText(event.getApiEndpoint(), MAX_URL_LEN));

        // Clamp browserInfo
        if (event.getBrowserInfo() != null && event.getBrowserInfo().length() > MAX_BROWSER_INFO_LEN) {
            event.setBrowserInfo(event.getBrowserInfo().substring(0, MAX_BROWSER_INFO_LEN));
        }

        // Clamp client-reported untrusted tenant & user
        if (event.getClientReportedTenantId() != null && event.getClientReportedTenantId().length() > 64) {
            event.setClientReportedTenantId(event.getClientReportedTenantId().substring(0, 64));
        }
        if (event.getClientReportedUserId() != null && event.getClientReportedUserId().length() > 64) {
            event.setClientReportedUserId(event.getClientReportedUserId().substring(0, 64));
        }

        return event;
    }

    public static String sanitizeText(String input, int maxLen) {
        if (input == null || input.isEmpty()) {
            return input;
        }

        String text = input;
        if (text.length() > maxLen) {
            text = text.substring(0, maxLen);
        }

        // Apply redactions in order
        text = PRIVATE_KEY_PATTERN.matcher(text).replaceAll("[REDACTED_KEY]");
        text = BEARER_PATTERN.matcher(text).replaceAll("Bearer [REDACTED]");
        text = JWT_PATTERN.matcher(text).replaceAll("[REDACTED_JWT]");
        text = PASSWORD_PATTERN.matcher(text).replaceAll("$1=[REDACTED]");
        text = API_KEY_PATTERN.matcher(text).replaceAll("$1=[REDACTED]");
        text = TOKEN_PATTERN.matcher(text).replaceAll("$1=[REDACTED]");

        // 1. Set-Cookie header redaction
        text = SET_COOKIE_HEADER_PATTERN.matcher(text).replaceAll("Set-Cookie: $1=[REDACTED]");

        // 2. Multi-cookie header redaction
        Matcher cookieMatcher = COOKIE_HEADER_PATTERN.matcher(text);
        if (cookieMatcher.find()) {
            StringBuffer sb = new StringBuffer();
            do {
                String headerVal = cookieMatcher.group(1);
                String[] parts = headerVal.split(";");
                StringBuilder replacedHeader = new StringBuilder("Cookie: ");
                for (int i = 0; i < parts.length; i++) {
                    String part = parts[i];
                    int eqIdx = part.indexOf('=');
                    if (eqIdx != -1) {
                        String key = part.substring(0, eqIdx).trim();
                        replacedHeader.append(key).append("=[REDACTED]");
                    } else {
                        replacedHeader.append(part.trim());
                    }
                    if (i < parts.length - 1) {
                        replacedHeader.append("; ");
                    }
                }
                cookieMatcher.appendReplacement(sb, Matcher.quoteReplacement(replacedHeader.toString()));
            } while (cookieMatcher.find());
            cookieMatcher.appendTail(sb);
            text = sb.toString();
        }

        // 3. Standalone cookie/session key redaction
        text = STANDALONE_COOKIE_PATTERN.matcher(text).replaceAll("$1=[REDACTED]");

        text = CSRF_PATTERN.matcher(text).replaceAll("$1=[REDACTED]");
        text = SENSITIVE_URL_PARAM_PATTERN.matcher(text).replaceAll("&param=[REDACTED]");
        text = EMAIL_PATTERN.matcher(text).replaceAll("[REDACTED_EMAIL]");
        text = PHONE_PATTERN.matcher(text).replaceAll("[REDACTED_PHONE]");
        text = PII_PATTERN.matcher(text).replaceAll("$1=[REDACTED]");

        return text;
    }
}
