package com.handigital.talenthiring.candidateservice.event;

public record CandidateUpdatedEvent(
        Integer candidateId,
        String tenantId,
        String email,
        String name,
        String recruiter
) {
}
