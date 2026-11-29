package com.handigital.talenthiring.notificationservice.securelink;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The explicit allowlist of secure links: for each notification type, which
 * links it requires and who resolves them. There is no generic or arbitrary
 * resolution — a resolver not named by a rule can never be used.
 *
 * Production (Step 10A): OFFER_REVIEW_LINK requires link "review", resolved by
 * offer-service, filling {{reviewLink}}, under OfferReviewUrlPolicy.
 * Candidate Lifecycle Step 3: CANDIDATE_ACTIVATION requires link "activation",
 * resolved by auth-service, filling {{activationLink}}, under
 * CandidateActivationUrlPolicy.
 */
public final class SecureLinkRules {

    public static final String OFFER_REVIEW_LINK = "OFFER_REVIEW_LINK";
    public static final String REVIEW_LINK_NAME = "review";
    public static final String OFFER_SERVICE_RESOLVER = "offer-service";
    public static final String REVIEW_LINK_VARIABLE = "reviewLink";

    public static final String CANDIDATE_ACTIVATION = "CANDIDATE_ACTIVATION";
    public static final String ACTIVATION_LINK_NAME = "activation";
    public static final String AUTH_SERVICE_RESOLVER = "auth-service";
    public static final String ACTIVATION_LINK_VARIABLE = "activationLink";

    private final Map<String, Map<String, SecureLinkRule>> byType;
    private final Set<String> resolvers;

    public SecureLinkRules(List<SecureLinkRule> rules) {
        Map<String, Map<String, SecureLinkRule>> byType = new HashMap<>();
        for (SecureLinkRule rule : rules) {
            Map<String, SecureLinkRule> links = byType.computeIfAbsent(rule.notificationType(), t -> new HashMap<>());
            if (links.putIfAbsent(rule.linkName(), rule) != null) {
                throw new IllegalStateException("Duplicate secure link rule " + rule.notificationType() + "/" + rule.linkName());
            }
        }
        byType.replaceAll((type, links) -> Map.copyOf(links));
        this.byType = Map.copyOf(byType);
        this.resolvers = rules.stream().map(SecureLinkRule::resolver).collect(Collectors.toUnmodifiableSet());
    }

    /** The Offer review rule alone (the Phase 11B rule set). */
    public static SecureLinkRules production(ResolvedUrlPolicy offerReviewUrlPolicy) {
        return new SecureLinkRules(List.of(offerReviewRule(offerReviewUrlPolicy)));
    }

    /** The production rule set: Offer review links and candidate activation links. */
    public static SecureLinkRules production(ResolvedUrlPolicy offerReviewUrlPolicy,
                                             ResolvedUrlPolicy candidateActivationUrlPolicy) {
        return new SecureLinkRules(List.of(
                offerReviewRule(offerReviewUrlPolicy),
                new SecureLinkRule(CANDIDATE_ACTIVATION, ACTIVATION_LINK_NAME, AUTH_SERVICE_RESOLVER,
                        ACTIVATION_LINK_VARIABLE, candidateActivationUrlPolicy)));
    }

    private static SecureLinkRule offerReviewRule(ResolvedUrlPolicy offerReviewUrlPolicy) {
        return new SecureLinkRule(
                OFFER_REVIEW_LINK, REVIEW_LINK_NAME, OFFER_SERVICE_RESOLVER, REVIEW_LINK_VARIABLE, offerReviewUrlPolicy);
    }

    /** The links this notification type requires, by link name; empty when it requires none. */
    public Map<String, SecureLinkRule> forType(String notificationType) {
        return byType.getOrDefault(notificationType, Map.of());
    }

    public boolean isRegisteredResolver(String resolver) {
        return resolvers.contains(resolver);
    }

    public Set<String> resolvers() {
        return resolvers;
    }
}
