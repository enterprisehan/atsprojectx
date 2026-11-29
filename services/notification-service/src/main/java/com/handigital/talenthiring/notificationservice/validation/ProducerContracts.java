package com.handigital.talenthiring.notificationservice.validation;

import com.handigital.talenthiring.notificationservice.entity.RecipientType;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Which producer may send a production notification type, and — where the
 * contract is fixed — exactly what it must send. Code-defined, like the type
 * registry. Types without an entry (test-only types) keep the generic rules.
 *
 * OFFER_REVIEW_LINK: only offer-service may send it (its variables and links
 *   keep the generic intake rules, unchanged).
 * CANDIDATE_ACTIVATION: only auth-service; a CANDIDATE recipient; exactly the
 *   display variables candidateName and activationExpiry (non-blank); and
 *   exactly one secure link, "activation". The link itself is never a
 *   variable — it is resolved from the reference at delivery time.
 */
public final class ProducerContracts {

    /**
     * @param sourceService      the only producer allowed to send the type
     * @param recipientType      required recipient type, or null for any
     * @param requiredVariables  exact variable set, or null for the generic rules
     * @param requiredLinks      exact secure-link names, or null for the generic rules
     */
    public record Contract(String sourceService, RecipientType recipientType,
                           Set<String> requiredVariables, Set<String> requiredLinks) {
    }

    public static final String AUTH_SERVICE = "auth-service";
    public static final String OFFER_SERVICE = "offer-service";

    private static final Map<String, Contract> CONTRACTS = Map.of(
            ProducerNotificationTypes.OFFER_REVIEW_LINK,
            new Contract(OFFER_SERVICE, null, null, null),
            ProducerNotificationTypes.CANDIDATE_ACTIVATION,
            new Contract(AUTH_SERVICE, RecipientType.CANDIDATE,
                    Set.of("candidateName", "activationExpiry"), Set.of("activation"))
    );

    private ProducerContracts() {
    }

    public static Optional<Contract> forType(String notificationType) {
        return Optional.ofNullable(CONTRACTS.get(notificationType));
    }
}
