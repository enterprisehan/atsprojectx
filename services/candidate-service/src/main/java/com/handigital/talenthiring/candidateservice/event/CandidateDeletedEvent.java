package com.handigital.talenthiring.candidateservice.event;

public record CandidateDeletedEvent(
        Integer candidateId,
        String tenantId,
        String email,
        String actorUsername
) {
}
