package com.handigital.talenthiring.offerservice.dto;

/**
 * One employment type: the Java value, its HRMS master-data label (null when
 * HRMS has none, i.e. TEMPORARY), the rate-card category it implies, the
 * commercial track (OFFER or RATE_CARD) a requisition of that type is meant to
 * follow, and whether a salaried Offer can be created for such a requisition
 * today. commercialTrack is the business intent and never changes with
 * configuration; offerAvailable is what the offer guard currently allows.
 */
public record EmploymentTypeOption(String value, String hrmsLabel, String category, String commercialTrack,
                                   boolean offerAvailable) {
}
