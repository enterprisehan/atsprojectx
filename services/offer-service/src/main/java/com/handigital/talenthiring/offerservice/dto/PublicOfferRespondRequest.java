package com.handigital.talenthiring.offerservice.dto;

/**
 * The candidate's answer. Only the token and the decision are read — tenant,
 * IDs, creator and status are never accepted (unknown JSON fields are
 * ignored); the offer is resolved entirely from the verified token.
 * Both fields are checked in PublicOfferService so a missing token gets the
 * same PUBLIC_TOKEN_MISSING answer here as on the review endpoint.
 */
public class PublicOfferRespondRequest {

    private String token;

    /** ACCEPT or DECLINE. */
    private String decision;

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
}
