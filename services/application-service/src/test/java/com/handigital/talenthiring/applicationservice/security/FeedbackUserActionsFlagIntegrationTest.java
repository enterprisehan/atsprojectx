package com.handigital.talenthiring.applicationservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED=false: only Interview Service's signed
 * event moves an application into a feedback status. The other values are in
 * FeedbackUserActionsFlagTrueIntegrationTest and FeedbackUserActionsFlagUnsetIntegrationTest.
 */
@SpringBootTest(properties = "application.interview-feedback.user-actions-enabled=false")
@AutoConfigureMockMvc
@Import(FeedbackUserActionsFlagTestSupport.TestJwtConfiguration.class)
class FeedbackUserActionsFlagIntegrationTest extends FeedbackUserActionsFlagTestSupport {

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        registry.add("interview-service.jwt.public-key", () -> pem(INTERVIEW_SERVICE_KEYS));
    }

    @Test
    void flagFalse_refusedOnEveryRoute() throws Exception {
        String anyone = user(ASSIGNED_HM, ADMIN);

        // Both actions, from every status they apply from.
        for (String[] move : new String[][] {
                {"L1_SCHEDULE", "l1.feedback", "L1_FEEDBACK"},
                {"CANDIDATE_RESCHEDULE", "l1.feedback", "L1_FEEDBACK"},
                {"PANEL_RESCHEDULE", "l1.feedback", "L1_FEEDBACK"},
                {"L2_SCHEDULE", "l2.feedback", "L2_FEEDBACK"}}) {
            UUID applicationId = saveAnother(TENANT_A, move[0]).getId();

            patchStatus(applicationId, anyone, "{\"action\":\"" + move[1] + "\"}").andExpect(status().isForbidden());
            patchStatus(applicationId, anyone, "{\"status\":\"" + move[2] + "\"}").andExpect(status().isForbidden());
            bulk(applicationId, anyone, move[2])
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.affected").value(0))
                    .andExpect(jsonPath("$.data.skipped", hasSize(1)));

            assertEquals(move[0], statusOf(applicationId));
            assertEquals(0, historyRows(applicationId));
        }

        // The idempotent branch: already at the target.
        patchStatus(saveAnother(TENANT_A, "L1_FEEDBACK").getId(), anyone, "{\"action\":\"l1.feedback\"}")
                .andExpect(status().isForbidden());
        // From a status the action does not apply to, it is still the refusal.
        patchStatus(saveAnother(TENANT_A, "SCREENING").getId(), anyone, "{\"action\":\"l2.feedback\"}")
                .andExpect(status().isForbidden());
    }

    @Test
    void flagFalse_notOffered() throws Exception {
        String admin = user(ASSIGNED_HM, ADMIN);

        actions(saveAnother(TENANT_A, "L1_SCHEDULE").getId(), admin)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].action", not(hasItem("l1.feedback"))));
        actions(saveAnother(TENANT_A, "L2_SCHEDULE").getId(), admin)
                .andExpect(jsonPath("$.data[*].action", not(hasItem("l2.feedback"))));
    }

    @Test
    void flagFalse_systemEventStillApplies() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID eventId = UUID.randomUUID();

        postOutcome(applicationId, token(applicationId, eventId), body(eventId, applicationId, "l1.feedback"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true));

        assertEquals("L1_FEEDBACK", statusOf(applicationId));
    }

    @Test
    void flagHasNoEffectOnDecisionRules() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_FEEDBACK").getId();

        patchStatus(applicationId, user(99, FEEDBACK_USER), "{\"action\":\"l1.select\"}").andExpect(status().isForbidden());
        patchStatus(applicationId, user(ASSIGNED_HM, FEEDBACK_USER), "{\"action\":\"l1.select\"}").andExpect(status().isOk());
    }

    @Test
    void flagHasNoEffectOnWorkQueues() throws Exception {
        save(TENANT_A, "L1_SCHEDULE");

        mockMvc.perform(get("/api/v1/applications/queues/interviews_assigned")
                        .header("Authorization", "Bearer " + user(ASSIGNED_HM, ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
    }
}
