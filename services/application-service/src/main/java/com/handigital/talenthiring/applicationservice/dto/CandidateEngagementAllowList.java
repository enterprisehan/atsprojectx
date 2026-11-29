package com.handigital.talenthiring.applicationservice.dto;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Second line of defence for the freelancer engagement relayed to the candidate
 * portal. Job Service already serves only its candidate-safe view; this keeps
 * that true even if Job Service ever returned more. Only the keys below survive,
 * at every level, so a new or unexpected field (a budget, payment basis,
 * milestone amount / percentage / payment conditions, option attributes) is
 * dropped rather than relayed. Fails closed: a new candidate-safe field must be
 * added here before candidates see it.
 */
public final class CandidateEngagementAllowList {

    private static final Set<String> OPTION_KEYS = Set.of("code", "label");
    private static final Set<String> OPTION_FIELDS = Set.of("pricingModel", "engagementType");
    private static final Set<String> MILESTONE_KEYS = Set.of("sequence", "description", "targetDate");
    private static final Set<String> STRING_LIST_FIELDS = Set.of("deliverables", "acceptanceCriteria");
    private static final Set<String> SCALAR_FIELDS = Set.of(
            "expectedHoursPerWeek", "projectOverview", "projectScope", "expectedStartDate", "expectedEndDate",
            "engagementOngoing", "timezoneOverlap", "availabilityNotes");

    private CandidateEngagementAllowList() {
    }

    public static Map<String, Object> filter(Map<String, Object> engagement) {
        if (engagement == null) {
            return null;
        }
        Map<String, Object> safe = new LinkedHashMap<>();
        for (String field : OPTION_FIELDS) {
            if (engagement.containsKey(field)) {
                safe.put(field, pick(engagement.get(field), OPTION_KEYS));
            }
        }
        if (engagement.get("availability") instanceof List<?> availability) {
            safe.put("availability", availability.stream().map(o -> pick(o, OPTION_KEYS)).toList());
        }
        if (engagement.get("milestones") instanceof List<?> milestones) {
            safe.put("milestones", milestones.stream().map(m -> pick(m, MILESTONE_KEYS)).toList());
        }
        for (String field : STRING_LIST_FIELDS) {
            if (engagement.get(field) instanceof List<?> items) {
                safe.put(field, items.stream().filter(String.class::isInstance).toList());
            }
        }
        for (String field : SCALAR_FIELDS) {
            Object value = engagement.get(field);
            if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
                if (engagement.containsKey(field)) {
                    safe.put(field, value);
                }
            }
        }
        return safe;
    }

    /** Only {@code allowed} keys with plain (non-nested) values; anything else is dropped. */
    private static Map<String, Object> pick(Object value, Set<String> allowed) {
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : allowed) {
            Object v = map.get(key);
            if (map.containsKey(key) && (v == null || v instanceof String || v instanceof Number
                    || v instanceof Boolean)) {
                out.put(key, v);
            }
        }
        return out;
    }
}
