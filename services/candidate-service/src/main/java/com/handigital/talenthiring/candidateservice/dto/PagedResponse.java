package com.handigital.talenthiring.candidateservice.dto;

import java.util.List;

/** External, 1-based pagination envelope — mirrors the shape Python's paginated
 * endpoints return and auth-service's own {@code PagedResponse}. */
public record PagedResponse<T>(List<T> items, long total, int page, int size, int pages) {
}
