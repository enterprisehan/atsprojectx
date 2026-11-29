package com.handigital.talenthiring.authservice.dto;

import java.util.List;

/** {@code ?page=} pagination envelope — mirrors the shape Python's
 * {@code GET /users/staff} returns when a page is requested. */
public record PagedResponse<T>(List<T> items, long total, int page, int size, int pages) {
}
