package com.handigital.talenthiring.applicationservice.dto;

/**
 * One work queue owned by the caller, with its live count (Python
 * {@code QueueSummary}). {@code blocking} marks work waiting ON the caller,
 * as opposed to work they only watch.
 */
public record QueueSummaryResponse(
        String key,
        String label,
        String description,
        boolean blocking,
        long count
) {
}
