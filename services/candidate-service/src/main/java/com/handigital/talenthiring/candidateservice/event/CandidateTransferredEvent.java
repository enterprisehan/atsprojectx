package com.handigital.talenthiring.candidateservice.event;

import java.util.Collection;

public record CandidateTransferredEvent(
        String tenantId,
        String fromRecruiter,
        String toRecruiter,
        Collection<Integer> candidateIds,
        int count
) {
}
