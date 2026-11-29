package com.handigital.talenthiring.offerservice.dto;

/**
 * Candidate rate card response request. The rate card and version are resolved
 * strictly from the verified token.
 */
public class PublicRateCardRespondRequest {

    private String token;

    /** ACCEPT or REQUEST_REVISION. */
    private String decision;

    /** Required for ACCEPT: candidate full name electronic signature. */
    private String signatureName;

    /** Required for REQUEST_REVISION: description of requested changes. */
    private String notes;

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }

    public String getSignatureName() {
        return signatureName;
    }

    public void setSignatureName(String signatureName) {
        this.signatureName = signatureName;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }
}

