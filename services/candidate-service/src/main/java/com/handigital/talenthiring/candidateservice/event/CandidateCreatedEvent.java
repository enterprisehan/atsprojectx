package com.handigital.talenthiring.candidateservice.event;

public record CandidateCreatedEvent(
        Integer candidateId,
        String tenantId,
        String email,
        String name,
        String recruiter
) {
}
