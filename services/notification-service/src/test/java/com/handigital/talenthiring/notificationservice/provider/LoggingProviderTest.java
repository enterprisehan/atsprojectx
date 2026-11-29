package com.handigital.talenthiring.notificationservice.provider;

import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(OutputCaptureExtension.class)
class LoggingProviderTest {

    private static final UUID NOTIFICATION_ID = UUID.fromString("0b6f3c8e-6a55-4d67-8a2f-2f6e7b9c1d10");
    private static final String EMAIL = "asha.candidate@example.com";

    /** Values a careless provider might leak; none of them may reach the log. */
    private static final List<String> SENSITIVE = List.of(
            EMAIL, "Asha Candidate", "variable-value-must-not-appear",
            "eyJhbGciOiJSUzI1NiJ9", "Bearer", "Authorization", "jti", "password", "http://", "https://",
            "opaque-reference-123");

    private final LoggingProvider provider = new LoggingProvider();

    @Test
    void isAChannelProvider_namedLogging() {
        ChannelProvider channelProvider = provider;
        assertEquals("logging", channelProvider.name());
    }

    @Test
    void validRequest_succeeds_withADeterministicProviderMessageId() {
        ProviderResult result = provider.deliver(request());

        assertTrue(result.isSuccess());
        assertEquals(ProviderResult.Outcome.SUCCESS, result.outcome());
        assertEquals("logging", result.providerName());
        assertEquals("logging-" + NOTIFICATION_ID, result.providerMessageId());
        assertNull(result.error());
        assertEquals(result, provider.deliver(request()));
    }

    @Test
    void logsSafeMetadataOnly(CapturedOutput output) {
        provider.deliver(request());

        String logged = output.getAll();
        assertTrue(logged.contains("Notification " + NOTIFICATION_ID + " delivered by provider=logging"), logged);
        assertTrue(logged.contains("type=INTAKE_TEST"), logged);
        assertTrue(logged.contains("recipientType=CANDIDATE"), logged);
        assertTrue(logged.contains("recipientId=501"), logged);
        assertTrue(logged.contains("result=SUCCESS"), logged);
        for (String sensitive : SENSITIVE) {
            assertFalse(logged.contains(sensitive), "log contains '" + sensitive + "': " + logged);
        }
    }

    @Test
    void requestToString_isRedacted() {
        String text = request().toString();

        assertTrue(text.contains(NOTIFICATION_ID.toString()));
        assertTrue(text.contains("variables=2 redacted"));
        for (String sensitive : SENSITIVE) {
            assertFalse(text.contains(sensitive), "toString contains '" + sensitive + "': " + text);
        }
    }

    @Test
    void requestCopiesItsVariables() {
        Map<String, Object> variables = new java.util.HashMap<>(Map.of("a", 1));
        DeliveryRequest request = new DeliveryRequest(NOTIFICATION_ID, "INTAKE_TEST", RecipientType.USER, "9",
                EMAIL, null, null, variables, null);
        variables.put("b", 2);

        assertEquals(Map.of("a", 1), request.variables());
    }

    private static DeliveryRequest request() {
        return new DeliveryRequest(NOTIFICATION_ID, "INTAKE_TEST", RecipientType.CANDIDATE, "501",
                EMAIL, "Asha Candidate", 1,
                Map.of("candidateName", "variable-value-must-not-appear", "attempt", 2),
                new DeliveryRequest.Content("Subject-must-not-appear", "Body-must-not-appear"));
    }

    @Test
    void renderedContent_isNeverLogged_orPrinted(CapturedOutput output) {
        DeliveryRequest request = request();

        provider.deliver(request);

        assertFalse(output.getAll().contains("Subject-must-not-appear"));
        assertFalse(output.getAll().contains("Body-must-not-appear"));
        assertFalse(request.toString().contains("must-not-appear"), request.toString());
        assertTrue(request.toString().contains("content=redacted"));
    }

    @Test
    void contentRejectsBlankBodiesAndHeaderBreakingSubjects() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new DeliveryRequest.Content("Subject", "  "));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new DeliveryRequest.Content("Subject\r\nBcc: x@example.com", "Body"));
        assertEquals("Body", new DeliveryRequest.Content(null, "Body").textBody());
    }
}
