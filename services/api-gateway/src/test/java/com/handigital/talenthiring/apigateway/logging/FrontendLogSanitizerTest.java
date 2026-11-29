package com.handigital.talenthiring.apigateway.logging;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FrontendLogSanitizerTest {

    @Test
    void redactsSensitiveFieldsAllCategories() {
        FrontendLogEvent event = new FrontendLogEvent();
        event.setMessage("Failed login with password=SecretPassword123! and apiKey=ak-999 and token=xyz123 and dob=1990-01-01");
        event.setStackTrace("Error with Bearer ya29.a0AfH6SM... and eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgN and Cookie: session=synthetic-session-value and X-CSRF-Token=csrf-secret-123 and XSRF-TOKEN=xsrf-val");
        event.setPageUrl("/jobs?token=secretTokenVal&other=123");
        event.setComponentStack("Error at User contact user@example.com or 555-123-4567 and ssn=123-45-6789");

        FrontendLogSanitizer.sanitize(event);

        assertThat(event.getMessage())
                .contains("password=[REDACTED]")
                .contains("apiKey=[REDACTED]")
                .contains("token=[REDACTED]")
                .contains("dob=[REDACTED]")
                .doesNotContain("SecretPassword123!")
                .doesNotContain("ak-999");

        assertThat(event.getStackTrace())
                .contains("Bearer [REDACTED]")
                .contains("[REDACTED_JWT]")
                .contains("Cookie: session=[REDACTED]")
                .contains("X-CSRF-Token=[REDACTED]")
                .contains("XSRF-TOKEN=[REDACTED]")
                .doesNotContain("synthetic-session-value")
                .doesNotContain("csrf-secret-123")
                .doesNotContain("xsrf-val");

        assertThat(event.getPageUrl())
                .contains("&param=[REDACTED]")
                .doesNotContain("secretTokenVal");

        assertThat(event.getComponentStack())
                .contains("[REDACTED_EMAIL]")
                .contains("[REDACTED_PHONE]")
                .contains("ssn=[REDACTED]")
                .doesNotContain("user@example.com")
                .doesNotContain("555-123-4567")
                .doesNotContain("123-45-6789");
    }

    @Test
    void redactsMultiCookieHeaderAndSetCookieVariants() {
        // 1. Cookie: session=SECRET1
        String t1 = FrontendLogSanitizer.sanitizeText("Cookie: session=SECRET1", 1024);
        assertThat(t1).isEqualTo("Cookie: session=[REDACTED]");
        assertThat(t1).doesNotContain("SECRET1");

        // 2. Cookie: session=SECRET1; other=SECRET2
        String t2 = FrontendLogSanitizer.sanitizeText("Cookie: session=SECRET1; other=SECRET2", 1024);
        assertThat(t2).isEqualTo("Cookie: session=[REDACTED]; other=[REDACTED]");
        assertThat(t2).doesNotContain("SECRET1").doesNotContain("SECRET2");

        // 3. Cookie: session=SECRET1; JSESSIONID=SECRET2; csrf=SECRET3
        String t3 = FrontendLogSanitizer.sanitizeText("Cookie: session=SECRET1; JSESSIONID=SECRET2; csrf=SECRET3", 1024);
        assertThat(t3).isEqualTo("Cookie: session=[REDACTED]; JSESSIONID=[REDACTED]; csrf=[REDACTED]");
        assertThat(t3).doesNotContain("SECRET1").doesNotContain("SECRET2").doesNotContain("SECRET3");

        // 4. Set-Cookie: JSESSIONID=SECRET1; Path=/; HttpOnly; Secure
        String t4 = FrontendLogSanitizer.sanitizeText("Set-Cookie: JSESSIONID=SECRET1; Path=/; HttpOnly; Secure", 1024);
        assertThat(t4).contains("Set-Cookie: JSESSIONID=[REDACTED]");
        assertThat(t4).doesNotContain("SECRET1");

        // 5. Standalone JSESSIONID=SECRET1
        String t5 = FrontendLogSanitizer.sanitizeText("Request failed with JSESSIONID=SECRET1 in parameters", 1024);
        assertThat(t5).isEqualTo("Request failed with JSESSIONID=[REDACTED] in parameters");
        assertThat(t5).doesNotContain("SECRET1");
    }

    @Test
    void enforcesCanonicalServiceNameAndLevel() {
        FrontendLogEvent event = new FrontendLogEvent();
        event.setServiceName("malicious-fake-service");
        event.setLevel("UNKNOWN_LEVEL");

        FrontendLogSanitizer.sanitize(event);

        assertThat(event.getServiceName()).isEqualTo("talent-hiring-frontend");
        assertThat(event.getLevel()).isEqualTo("ERROR");
    }

    @Test
    void clampsLongFields() {
        FrontendLogEvent event = new FrontendLogEvent();
        event.setMessage("A".repeat(2000));
        event.setStackTrace("B".repeat(6000));

        FrontendLogSanitizer.sanitize(event);

        assertThat(event.getMessage().length()).isEqualTo(1024);
        assertThat(event.getStackTrace().length()).isEqualTo(4096);
    }
}
