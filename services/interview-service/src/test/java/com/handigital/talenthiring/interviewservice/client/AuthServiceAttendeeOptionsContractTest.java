package com.handigital.talenthiring.interviewservice.client;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * The consumer half of the attendee-options contract. auth-service's
 * AttendeeOptionsResponseContractTest checks that its real response DTO and
 * endpoint produce this same file, so neither side can change the shape alone.
 */
class AuthServiceAttendeeOptionsContractTest {

    private static final String BASE_URL = "http://auth-service";

    @Test
    void theRealResponseShape_resolvesAccounts() throws Exception {
        String contract = new ClassPathResource("contracts/auth-attendee-options.json")
                .getContentAsString(StandardCharsets.UTF_8);
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo(BASE_URL + "/api/v1/users/attendee-options"))
                .andRespond(withSuccess(contract, MediaType.APPLICATION_JSON));

        AuthServiceClient.AttendeeDirectory directory =
                new AuthServiceClient(builder.build()).resolveAttendeeUserIds("Bearer caller");

        assertTrue(directory.available());
        assertEquals(7, directory.userIdFor("ada.panel@example.com"));
        assertNull(directory.userIdFor("gone.panel@example.com"), "inactive accounts are skipped");
        assertTrue(directory.isAmbiguous("twin@example.com"));
        assertFalse(directory.isAmbiguous("ada.panel@example.com"));
    }
}
