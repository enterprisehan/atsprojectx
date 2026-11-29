package com.handigital.talenthiring.offerservice.dto;

import java.util.List;

/** One page of rate cards: the same 1-based pagination shape as OfferListResponse. */
public record RateCardListResponse(List<RateCardResponse> items, long total, int page, int size, int pages) {
}
