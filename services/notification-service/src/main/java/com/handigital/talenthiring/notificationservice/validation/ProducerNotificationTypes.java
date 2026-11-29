package com.handigital.talenthiring.notificationservice.validation;

import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * The production registry: a code-defined allowlist, not configuration. A
 * type is added only together with its template and producer contract.
 *
 * OFFER_REVIEW_LINK (Phase 11B step 9B): the candidate's offer-review email,
 * template notification-templates/OFFER_REVIEW_LINK/v1-en.json. Its reviewLink
 * is never accepted as an intake variable (keys ending in "link" are refused);
 * it is resolved from the opaque secureLinks reference at delivery time by a
 * later step. Tests register a test-only type through their own registry bean.
 *
 * CANDIDATE_ACTIVATION (Candidate Lifecycle Step 3): the candidate's account
 * activation email from auth-service, template
 * notification-templates/CANDIDATE_ACTIVATION/v1-en.json. Its activationLink
 * comes only from secureLinks.activation, resolved by auth-service at
 * delivery time. Its producer contract is in ProducerContracts.
 */
@Component
public class ProducerNotificationTypes implements NotificationTypeRegistry {

    public static final String OFFER_REVIEW_LINK = "OFFER_REVIEW_LINK";
    public static final String CANDIDATE_ACTIVATION = "CANDIDATE_ACTIVATION";

    static final Set<String> SUPPORTED = Set.of(OFFER_REVIEW_LINK, CANDIDATE_ACTIVATION);

    @Override
    public boolean isSupported(String notificationType) {
        return SUPPORTED.contains(notificationType);
    }
}
