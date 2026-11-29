package com.handigital.talenthiring.notificationservice.provider;

import java.util.Objects;

/**
 * What a provider made of one delivery. Same three-way classification as
 * offer-service's outbox relay: the dispatcher (Phase 11C) retries a
 * RETRYABLE_FAILURE and gives up on a PERMANENT_FAILURE.
 *
 * providerMessageId is the provider's own reference for a SUCCESS; error is a
 * short, fixed, safe description for a failure — never a provider response
 * body, credential or recipient detail.
 */
public record ProviderResult(Outcome outcome, String providerName, String providerMessageId, String error) {

    public enum Outcome {
        SUCCESS,
        RETRYABLE_FAILURE,
        PERMANENT_FAILURE
    }

    public ProviderResult {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(providerName, "providerName");
    }

    public static ProviderResult success(String providerName, String providerMessageId) {
        return new ProviderResult(Outcome.SUCCESS, providerName, providerMessageId, null);
    }

    public static ProviderResult retryableFailure(String providerName, String error) {
        return new ProviderResult(Outcome.RETRYABLE_FAILURE, providerName, null, error);
    }

    public static ProviderResult permanentFailure(String providerName, String error) {
        return new ProviderResult(Outcome.PERMANENT_FAILURE, providerName, null, error);
    }

    public boolean isSuccess() {
        return outcome == Outcome.SUCCESS;
    }
}
