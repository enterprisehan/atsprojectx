package com.handigital.talenthiring.applicationservice.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public record LogisticsResponse(
        UUID applicationId,
        String candidateName,
        String jobTitle,
        boolean alreadySubmitted,
        String logistics,
        OffsetDateTime logisticsSubmittedAt,
        String status
) {
}