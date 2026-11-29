package com.handigital.talenthiring.applicationservice.dto;

import java.util.List;

/** External, 1-based pagination envelope — same shape as candidate-service's and job-service's. */
public record PagedResponse<T>(List<T> items, long total, int page, int size, int pages) {
}
