package com.handigital.talenthiring.applicationservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED=true, the rollout window: a pre-Part-B
 * interview-service still syncs with the panelist's token, so users may take the
 * feedback actions. The signed event and the decision rules work as ever, and a
 * user who moves first never makes an application advance twice.
 */
@SpringBootTest(properties = "application.interview-feedback.user-actions-enabled=true")
@AutoConfigureMockMvc
@Import(FeedbackUserActionsFlagTestSupport.TestJwtConfiguration.class)
class FeedbackUserActionsFlagTrueIntegrationTest extends FeedbackUserActionsFlagTestSupport {

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        registry.add("interview-service.jwt.public-key", () -> pem(INTERVIEW_SERVICE_KEYS));
    }

    @Test
    void flagTrue_userWithPermissionMayMoveToFeedback() throws Exception {
        String panelist = user(99, FEEDBACK_USER);

        patchStatus(saveAnother(TENANT_A, "L1_SCHEDULE").getId(), panelist, "{\"action\":\"l1.feedback\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("L1_FEEDBACK"));
        patchStatus(saveAnother(TENANT_A, "L2_SCHEDULE").getId(), panelist, "{\"status\":\"L2_FEEDBACK\"}")
                .andExpect(status().isOk());
        actions(saveAnother(TENANT_A, "L1_SCHEDULE").getId(), panelist)
                .andExpect(jsonPath("$.data[*].action", hasItem("l1.feedback")));
    }

    @Test
    void flagTrue_stillNeedsInterviewFeedback() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();

        patchStatus(applicationId, user(99, java.util.List.of("candidate.view", "job.manage")), "{\"action\":\"l1.feedback\"}")
                .andExpect(status().isForbidden());

        assertEquals("L1_SCHEDULE", statusOf(applicationId));
    }

    @Test
    void flagTrue_systemEventStillApplies() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID eventId = UUID.randomUUID();

        postOutcome(applicationId, token(applicationId, eventId), body(eventId, applicationId, "l1.feedback"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true));
    }

    @Test
    void flagHasNoEffectOnDecisionRules() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_FEEDBACK").getId();

        patchStatus(applicationId, user(99, FEEDBACK_USER), "{\"action\":\"l1.select\"}").andExpect(status().isForbidden());
    }

    @Test
    void userMovesFirst_thenEvent_isAlreadyApplied_withOneHistoryRow() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        patchStatus(applicationId, user(99, FEEDBACK_USER), "{\"action\":\"l1.feedback\"}").andExpect(status().isOk());
        UUID eventId = UUID.randomUUID();

        postOutcome(applicationId, token(applicationId, eventId), body(eventId, applicationId, "l1.feedback"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false))
                .andExpect(jsonPath("$.alreadyApplied").value(true))
                .andExpect(jsonPath("$.appliedByThisEvent").value(false));

        assertEquals("L1_FEEDBACK", statusOf(applicationId));
        assertEquals(1, historyRows(applicationId));
    }
}
