package com.handigital.talenthiring.auditservice.security;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class SanitizationUtils {

    private SanitizationUtils() {
    }

    private static final Set<String> SENSITIVE_KEY_SUBSTRINGS = Set.of(
            "password", "secret", "token", "jwt", "authorization", "cookie",
            "key", "credential", "hash", "cvv", "ssn", "private"
    );

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\r\\n\\t\\u0000-\\u001F\\u007F]");

    public static Map<String, Object> redactMap(Map<String, Object> map) {
        if (map == null) return null;
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (isSensitiveKey(key)) {
                result.put(key, "[REDACTED]");
            } else {
                result.put(key, redactValue(value));
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Object redactValue(Object value) {
        if (value instanceof Map<?, ?> m) {
            return redactMap((Map<String, Object>) m);
        } else if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            for (Object item : list) {
                copy.add(redactValue(item));
            }
            return copy;
        } else if (value instanceof String s) {
            if (looksLikeJwt(s)) {
                return "[REDACTED_TOKEN]";
            }
            return sanitizeText(s, 1000);
        }
        return value;
    }

    public static boolean isSensitiveKey(String key) {
        if (key == null) return false;
        String lower = key.toLowerCase(Locale.ROOT);
        for (String sub : SENSITIVE_KEY_SUBSTRINGS) {
            if (lower.contains(sub)) return true;
        }
        return false;
    }

    public static boolean looksLikeJwt(String text) {
        if (text == null || text.length() < 30) return false;
        int firstDot = text.indexOf('.');
        if (firstDot > 0) {
            int secondDot = text.indexOf('.', firstDot + 1);
            return secondDot > firstDot;
        }
        return false;
    }

    public static String sanitizeText(String text, int maxLength) {
        if (text == null) return null;
        String cleaned = CONTROL_CHARS.matcher(text).replaceAll(" ").trim();
        if (cleaned.length() > maxLength) {
            return cleaned.substring(0, maxLength);
        }
        return cleaned;
    }
}
