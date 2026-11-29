package com.handigital.talenthiring.applicationservice.event;

import java.util.UUID;

/** {@code agree = true} is the JDConfirmed case, {@code false} is JDDeclined. */
public record JdConfirmationRespondedEvent(UUID applicationId, String tenantId, boolean agree) {
}
