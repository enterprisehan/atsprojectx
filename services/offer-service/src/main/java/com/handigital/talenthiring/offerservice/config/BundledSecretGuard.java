package com.handigital.talenthiring.offerservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Refuses to start under a production profile while {@code offer.public-token.secret}
 * (OFFER_PUBLIC_TOKEN_SECRET, the HMAC secret of candidate offer review links) is still
 * application.yaml's {@code local-development-...} default: that value is in
 * the repository, so anyone could forge those links with it.
 */
@Configuration
public class BundledSecretGuard {

    public BundledSecretGuard(Environment environment, @Value("${offer.public-token.secret}") String secret) {
        BundledKeyPolicy.rejectDevelopmentSecretInProduction(environment, "OFFER_PUBLIC_TOKEN_SECRET", secret);
    }
}
