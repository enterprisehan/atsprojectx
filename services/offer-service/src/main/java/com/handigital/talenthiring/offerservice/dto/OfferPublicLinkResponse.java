package com.handigital.talenthiring.offerservice.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * The candidate-facing review link for one offer, returned only to staff who
 * may manage the offer. The raw token lives only inside {@code reviewUrl} and
 * is never stored — issuing a new link replaces (revokes) the previous one.
 */
public record OfferPublicLinkResponse(
        UUID offerId,
        String reviewUrl,
        OffsetDateTime linkExpiresAt
) {
}
