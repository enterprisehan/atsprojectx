package com.handigital.talenthiring.applicationservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** With the flag not set anywhere, it fails closed: the same as false. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(FeedbackUserActionsFlagTestSupport.TestJwtConfiguration.class)
class FeedbackUserActionsFlagUnsetIntegrationTest extends FeedbackUserActionsFlagTestSupport {

    @Autowired
    private Environment environment;

    @Test
    void flagUnset_behavesAsFalse() throws Exception {
        assertEquals(null, System.getenv("INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED"));
        assertEquals("false", environment.getProperty("application.interview-feedback.user-actions-enabled"));
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();

        patchStatus(applicationId, user(ASSIGNED_HM, ADMIN), "{\"action\":\"l1.feedback\"}").andExpect(status().isForbidden());

        assertEquals("L1_SCHEDULE", statusOf(applicationId));
    }
}
