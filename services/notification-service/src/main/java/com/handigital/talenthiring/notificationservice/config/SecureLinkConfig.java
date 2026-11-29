package com.handigital.talenthiring.notificationservice.config;

import com.handigital.talenthiring.notificationservice.client.AuthServiceActivationLinkResolver;
import com.handigital.talenthiring.notificationservice.securelink.CandidateActivationUrlPolicy;
import com.handigital.talenthiring.notificationservice.securelink.OfferReviewUrlPolicy;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkResolver;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkRules;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

/**
 * The secure-link contract (Step 10A) and its resolvers.
 *
 * OFFER_REVIEW_LINK: no resolver is deployed yet, so its review link answers
 * RESOLVER_UNAVAILABLE until the Offer integration adds one.
 *
 * CANDIDATE_ACTIVATION (Candidate Lifecycle Step 3): resolved by Auth through
 * AuthServiceActivationLinkResolver. It needs auth-service.base-url and
 * Notification Service's own service-token key
 * (notification-service.service-token.private-key; nothing is bundled) —
 * without them every activation link fails closed.
 *
 * No allowed host is configured by default for either link, so every resolved
 * URL is refused until the environment names the candidate-facing frontend host(s).
 */
@Configuration
public class SecureLinkConfig {

    private static final Logger log = LoggerFactory.getLogger(SecureLinkConfig.class);

    @Bean
    public SecureLinkRules secureLinkRules(
            @Value("${notification.secure-links.offer-review.allowed-hosts:}") Set<String> offerHosts,
            @Value("${notification.secure-links.offer-review.path:" + OfferReviewUrlPolicy.DEFAULT_PATH + "}") String offerPath,
            @Value("${notification.secure-links.candidate-activation.allowed-hosts:}") Set<String> activationHosts,
            @Value("${notification.secure-links.candidate-activation.path:" + CandidateActivationUrlPolicy.DEFAULT_PATH + "}")
            String activationPath,
            @Value("${notification.secure-links.candidate-activation.allow-local-http:false}") boolean activationAllowLocalHttp) {
        CandidateActivationUrlPolicy activationPolicy =
                new CandidateActivationUrlPolicy(activationHosts, activationPath, activationAllowLocalHttp);
        if (activationPolicy.allowsLocalHttp()) {
            log.warn("LOCAL DEVELOPMENT ONLY: candidate activation links may use plain http for a listed "
                    + "localhost/127.0.0.1 host (notification.secure-links.candidate-activation.allow-local-http=true). "
                    + "Never enable this in a shared or production environment.");
        }
        return SecureLinkRules.production(
                new OfferReviewUrlPolicy(offerHosts, offerPath),
                activationPolicy);
    }

    @Bean
    public AuthServiceActivationLinkResolver authServiceActivationLinkResolver(
            @Value("${auth-service.base-url:}") String baseUrl,
            @Value("${auth-service.connect-timeout:2s}") Duration connectTimeout,
            @Value("${auth-service.read-timeout:5s}") Duration readTimeout,
            @Value("${notification-service.service-token.private-key:}") String privateKey) throws Exception {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        String cleanBaseUrl = baseUrl != null ? baseUrl.trim() : "";
        RestClient restClient = RestClient.builder()
                .baseUrl(cleanBaseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor((req, reqBody, execution) -> {
                    String correlationId = MDC.get("correlationId");
                    if (correlationId != null && !correlationId.isBlank()) {
                        req.getHeaders().set("X-Correlation-Id", correlationId);
                    }
                    return execution.execute(req, reqBody);
                })
                .build();
        return new AuthServiceActivationLinkResolver(restClient, signingKey(privateKey),
                !cleanBaseUrl.isBlank());
    }

    @Bean
    public SecureLinkService secureLinkService(SecureLinkRules secureLinkRules,
                                               ObjectProvider<SecureLinkResolver> resolvers) {
        return new SecureLinkService(secureLinkRules, resolvers.orderedStream().toList());
    }

    /** Notification Service's own RS256 service-token key, or null when not configured. Never logged. */
    static PrivateKey signingKey(String configured) throws Exception {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        String pem = configured.trim();
        if (!configured.contains("-----BEGIN")) {
            Path path = Path.of(configured);
            if (!Files.exists(path)) {
                throw new IllegalStateException("Configured Notification Service private key path does not exist: " + configured);
            }
            pem = Files.readString(path, StandardCharsets.UTF_8);
        }
        String body = pem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
    }
}
