package com.handigital.talenthiring.apigateway.route;

import org.springframework.web.servlet.function.RequestPredicate;

import java.util.regex.Pattern;

/**
 * Predicates for the Offer Service routes. They mirror the offer rules in
 * {@code frontend/vite.config.js}: only the offer calls the frontend has
 * migrated reach Offer Service, and every legacy offer call (integer IDs,
 * {@code candidate_id=}, {@code /employment-types}, Make Offer's unmarked
 * {@code POST /offers}) stays off it.
 */
public final class OfferRoutePredicates {

    /** One Offer Service offer, optionally with a sub-path. Offer Service IDs are UUIDs; legacy IDs are integers. */
    private static final Pattern OFFER_UUID_PATH = Pattern.compile(
            "^/api/v1/offers/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}(?:/.*)?$");

    private OfferRoutePredicates() {
    }

    public static RequestPredicate offerIdIsUuid() {
        return request -> OFFER_UUID_PATH.matcher(request.path()).matches();
    }

    /** True when the query string carries {@code name}, whatever its value. */
    public static RequestPredicate hasQueryParam(String name) {
        return request -> request.param(name).isPresent();
    }

    /**
     * True when {@code name} carries exactly {@code value}, ignoring case — the
     * same comparison as the Vite proxy's {@code routedByHeader}.
     */
    public static RequestPredicate headerEqualsIgnoreCase(String name, String value) {
        return request -> request.headers().header(name).stream().anyMatch(value::equalsIgnoreCase);
    }
}
