package com.handigital.talenthiring.apigateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.Objects;

/**
 * Base URLs of the services the gateway proxies to, bound from
 * {@code gateway.services.*}. Notification Service is deliberately absent: it is
 * internal-only and has no public route. Rate Card gets an entry only once that
 * service exists. {@code legacy} is the legacy Python backend, used only for the
 * few public APIs not yet migrated to Java.
 */
@ConfigurationProperties("gateway.services")
public record GatewayServicesProperties(
        URI auth,
        URI job,
        URI candidate,
        URI application,
        URI document,
        URI interview,
        URI offer,
        URI legacy,
        URI ai,
        URI audit) {

    public GatewayServicesProperties {
        Objects.requireNonNull(auth, "gateway.services.auth is required");
        Objects.requireNonNull(job, "gateway.services.job is required");
        Objects.requireNonNull(candidate, "gateway.services.candidate is required");
        Objects.requireNonNull(application, "gateway.services.application is required");
        Objects.requireNonNull(document, "gateway.services.document is required");
        Objects.requireNonNull(interview, "gateway.services.interview is required");
        Objects.requireNonNull(offer, "gateway.services.offer is required");
        Objects.requireNonNull(legacy, "gateway.services.legacy is required");
        Objects.requireNonNull(ai, "gateway.services.ai is required");
        Objects.requireNonNull(audit, "gateway.services.audit is required");
    }
}
