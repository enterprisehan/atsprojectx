package com.handigital.talenthiring.jobservice.entity;

/**
 * Employment types are WORKFLOW types, not configurable options: code branches
 * on them (offer vs rate card, fixed term, budget period). Their label and
 * rules live here once and are served read-only by GET /api/v1/jobs/reference
 * (V20, decision D5), so the frontend never keeps its own copy.
 */
public enum EmploymentType {
    FULL_TIME("Full-time", false, PayPeriod.YEAR, CommercialTrack.OFFER),
    PART_TIME("Part-time", false, PayPeriod.YEAR, CommercialTrack.OFFER),
    CONTRACT("Contract", true, PayPeriod.MONTH, CommercialTrack.OFFER),
    /** Decision A of the Python migration plan; maps to HRMS "Consultant". */
    CONSULTANT("Consultant", false, PayPeriod.YEAR, CommercialTrack.OFFER),
    INTERNSHIP("Internship", true, PayPeriod.MONTH, CommercialTrack.OFFER),
    /** A fixed-period payroll hire; kept distinct from FREELANCER (P0 decision D1). */
    TEMPORARY("Temporary", false, PayPeriod.YEAR, CommercialTrack.OFFER),
    /**
     * A freelance engagement (P0 decision D2). Before V17 the requisition form
     * saved "Freelancer" as TEMPORARY; those rows are not converted, HR
     * reclassifies them after the read-only audit. Its budget is quoted in the
     * selected pricing model's unit (V19), so it has no fixed pay period.
     */
    FREELANCER("Freelancer", false, PayPeriod.PRICING_MODEL, CommercialTrack.RATE_CARD);

    /** What an employee budget is quoted per; a freelancer's comes from the pricing model. */
    public enum PayPeriod { YEAR, MONTH, PRICING_MODEL }

    /** How the hire is agreed: an employment offer, or a rate card on the application. */
    public enum CommercialTrack { OFFER, RATE_CARD }

    private final String label;
    private final boolean fixedTerm;
    private final PayPeriod payPeriod;
    private final CommercialTrack commercialTrack;

    EmploymentType(String label, boolean fixedTerm, PayPeriod payPeriod, CommercialTrack commercialTrack) {
        this.label = label;
        this.fixedTerm = fixedTerm;
        this.payPeriod = payPeriod;
        this.commercialTrack = commercialTrack;
    }

    public String label() {
        return label;
    }

    /** Runs for a fixed term and carries contractDurationMonths. */
    public boolean isFixedTerm() {
        return fixedTerm;
    }

    public PayPeriod payPeriod() {
        return payPeriod;
    }

    public CommercialTrack commercialTrack() {
        return commercialTrack;
    }
}
