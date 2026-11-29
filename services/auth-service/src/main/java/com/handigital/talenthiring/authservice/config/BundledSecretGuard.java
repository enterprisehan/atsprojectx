package com.handigital.talenthiring.authservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Refuses to start while {@code auth.candidate.activation-link-secret}
 * (AUTH_CANDIDATE_ACTIVATION_LINK_SECRET, the HMAC secret of candidate activation links) is still
 * application.yaml's {@code local-development-...} default — that value is in the repository,
 * so anyone could forge those links with it — unless {@code AUTH_INSECURE_DEVELOPMENT_MODE=true}
 * (see {@link BundledKeyPolicy}; no longer inferred from profile names).
 */
@Configuration
public class BundledSecretGuard {

    public BundledSecretGuard(Environment environment, @Value("${auth.candidate.activation-link-secret}") String secret) {
        BundledKeyPolicy.rejectDevelopmentSecretOutsideDevelopment(environment, "AUTH_CANDIDATE_ACTIVATION_LINK_SECRET", secret);
    }
}
