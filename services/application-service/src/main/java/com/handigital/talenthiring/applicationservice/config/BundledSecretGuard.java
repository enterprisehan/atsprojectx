package com.handigital.talenthiring.applicationservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Refuses to start under a production profile while {@code application.public-token.secret}
 * (APPLICATION_PUBLIC_TOKEN_SECRET, the HMAC secret of candidate logistics and JD-confirmation links) is still
 * application.yaml's {@code local-development-...} default: that value is in
 * the repository, so anyone could forge those links with it.
 */
@Configuration
public class BundledSecretGuard {

    public BundledSecretGuard(Environment environment, @Value("${application.public-token.secret}") String secret) {
        BundledKeyPolicy.rejectDevelopmentSecretInProduction(environment, "APPLICATION_PUBLIC_TOKEN_SECRET", secret);
    }
}
