package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxEvent;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Builds the outbox event for a closed panel (version 1). Called once, in the
 * transaction that closes the panel, from the interview row as it stands then.
 * Nothing rebuilds it afterwards: retries send what was stored here.
 */
@Component
public class InterviewPanelOutcomeEvents {

    public static final int EVENT_VERSION = 1;
    public static final String PANEL_COMPLETED = "InterviewPanelCompleted";

    /**
     * The exact body Application Service receives. A fixed record, so nothing else
     * (names, ratings, comments) can leak in. There is no tenant: Application
     * Service takes that only from the signed token.
     */
    record PanelOutcomePayload(
            UUID eventId,
            String eventType,
            int eventVersion,
            UUID interviewId,
            UUID applicationId,
            Integer candidateId,
            UUID jobId,
            String action,
            String occurredAt
    ) {
    }

    private final JsonMapper jsonMapper;

    public InterviewPanelOutcomeEvents(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public InterviewOutboxEvent panelCompleted(Interview interview, String action, OffsetDateTime occurredAt) {
        UUID eventId = UUID.randomUUID();
        PanelOutcomePayload payload = new PanelOutcomePayload(
                eventId,
                PANEL_COMPLETED,
                EVENT_VERSION,
                interview.getId(),
                interview.getApplicationId(),
                interview.getCandidateId(),
                interview.getJobId(),
                action,
                occurredAt.toString()
        );
        return InterviewOutboxEvent.pending(eventId, interview.getTenantId(), interview.getId(),
                interview.getApplicationId(), PANEL_COMPLETED, EVENT_VERSION,
                jsonMapper.writeValueAsString(payload), occurredAt);
    }
}
