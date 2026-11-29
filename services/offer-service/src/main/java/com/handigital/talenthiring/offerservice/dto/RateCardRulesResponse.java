package com.handigital.talenthiring.offerservice.dto;

import java.util.List;
import java.util.Map;

/**
 * Everything the rate-card form needs to shape itself, in one call (legacy
 * {@code GET /rate-cards/card-rules}), so the form and the server validator
 * cannot drift.
 */
public record RateCardRulesResponse(
        List<String> employmentTypes,
        List<String> autoInvoiceable,
        List<String> capRequiredFor,
        Map<String, EmploymentTypeRule> byEmploymentType
) {

    public record EmploymentTypeRule(String category, List<String> billingTypes) {
    }
}
