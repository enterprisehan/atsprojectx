package com.handigital.talenthiring.applicationservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Why the runbook's rollback order matters. A pre-Part-B interview-service moves the
 * application with the panelist's token. If the flag is still false when that image
 * comes back, the call is refused and the application stays where it is; the old
 * image then reports its 503 to the panelist. The same-order case with the flag true
 * is FeedbackUserActionsFlagTrueIntegrationTest.
 */
@SpringBootTest(properties = "application.interview-feedback.user-actions-enabled=false")
@AutoConfigureMockMvc
@Import(FeedbackUserActionsFlagTestSupport.TestJwtConfiguration.class)
class PanelOutcomeRolloutSequenceIntegrationTest extends FeedbackUserActionsFlagTestSupport {

    @Test
    void oldImageBehaviour_withFlagFalse_fails403_andSavesNothingOnTheApplication() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();

        // Exactly the call the old image makes after saving the feedback.
        patchStatus(applicationId, user(21, FEEDBACK_USER), "{\"action\":\"l1.feedback\"}")
                .andExpect(status().isForbidden());

        assertEquals("L1_SCHEDULE", statusOf(applicationId));
        assertEquals(0, historyRows(applicationId));
    }
}
