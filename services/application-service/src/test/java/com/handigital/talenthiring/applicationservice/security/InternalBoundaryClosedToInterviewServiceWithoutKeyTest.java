package com.handigital.talenthiring.applicationservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** With no Interview Service public key configured, even a perfectly formed token of its own is rejected. */
@SpringBootTest
@AutoConfigureMockMvc
class InternalBoundaryClosedToInterviewServiceWithoutKeyTest extends InterviewPanelOutcomeTestSupport {

    @Test
    void aWellFormedToken_is401_andNothingMoves() throws Exception {
        cleanDatabase();
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID eventId = UUID.randomUUID();

        postOutcome(applicationId, token(applicationId, eventId), body(eventId, applicationId, "l1.feedback"))
                .andExpect(status().isUnauthorized());

        assertEquals("L1_SCHEDULE", statusOf(applicationId));
    }
}
