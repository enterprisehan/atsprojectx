package com.handigital.talenthiring.applicationservice.dto;

import java.util.UUID;

/**
 * One row of a work queue: the application (which owns status) plus the
 * candidate display fields the queue table shows. Candidate fields are
 * null when candidate-service no longer returns that candidate.
 */
public record QueueItemResponse(
        UUID applicationId,
        Integer candidateId,
        UUID jobId,
        String jobTitle,
        String status,
        String name,
        String position,
        String client,
        String recruiter
) {
}
