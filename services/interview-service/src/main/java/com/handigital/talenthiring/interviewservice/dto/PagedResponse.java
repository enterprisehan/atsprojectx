package com.handigital.talenthiring.interviewservice.dto;

import java.util.List;

/** External, 1-based pagination envelope — same shape as Job Service's and
 * Candidate Service's {@code PagedResponse}. */
public record PagedResponse<T>(List<T> items, long total, int page, int size, int pages) {
}
