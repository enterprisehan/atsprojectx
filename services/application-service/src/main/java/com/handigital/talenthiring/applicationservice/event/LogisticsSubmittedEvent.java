package com.handigital.talenthiring.applicationservice.event;

import java.util.UUID;

public record LogisticsSubmittedEvent(UUID applicationId, String tenantId) {
}
