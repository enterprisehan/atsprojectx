package com.handigital.talenthiring.offerservice.dto;

import java.util.List;

/**
 * One page of offers — the same external, 1-based pagination shape as
 * Interview, Job and Candidate Service's {@code PagedResponse}.
 */
public record OfferListResponse(List<OfferResponse> items, long total, int page, int size, int pages) {
}
