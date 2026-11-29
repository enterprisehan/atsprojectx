package com.handigital.talenthiring.applicationservice.client;

/**
 * The subset of candidate-service's {@code CandidateSummaryResponse} a work
 * queue row displays, plus {@code recruiter} for queue scoping. Unknown JSON
 * fields are ignored by the configured Jackson mapper.
 */
public record CandidateQueueRow(
        Integer id,
        String name,
        String position,
        String client,
        String recruiter
) {
}
