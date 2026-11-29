package com.handigital.talenthiring.auditservice.logging;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;

import static org.assertj.core.api.Assertions.assertThat;

class StructuredLoggingTest {

    private static final Logger log = LoggerFactory.getLogger(StructuredLoggingTest.class);

    @Test
    void testStructuredJsonOutputAndMdcFields() throws Exception {
        ByteArrayOutputStream outContent = new ByteArrayOutputStream();
        PrintStream originalOut = System.out;
        try {
            System.setOut(new PrintStream(outContent));

            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            JoranConfigurator configurator = new JoranConfigurator();
            configurator.setContext(context);
            context.reset();
            try (InputStream is = getClass().getResourceAsStream("/logback-spring.xml")) {
                configurator.doConfigure(is);
            }

            MDC.put("correlationId", "test-corr-12345");
            MDC.put("tenantId", "tenant-alpha");
            MDC.put("userId", "usr-8899");
            MDC.put("userRole", "RECRUITER");
            MDC.put("httpMethod", "POST");
            MDC.put("apiEndpoint", "/api/v1/audit/events");
            MDC.put("httpStatus", "201");
            MDC.put("executionDurationMs", "15");

            log.info("Test structured event processed");

            MDC.clear();
        } finally {
            System.setOut(originalOut);
        }

        String output = outContent.toString();
        System.out.println("Captured Log Output:\n" + output);

        assertThat(output).contains("\"service\":\"audit-service\"");
        assertThat(output).contains("\"serviceName\":\"audit-service\"");
        assertThat(output).contains("\"level\":\"INFO\"");
        assertThat(output).contains("\"loggerName\":\"com.handigital.talenthiring.auditservice.logging.StructuredLoggingTest\"");
        assertThat(output).contains("\"threadName\":");
        assertThat(output).contains("\"correlationId\":\"test-corr-12345\"");
        assertThat(output).contains("\"tenantId\":\"tenant-alpha\"");
        assertThat(output).contains("\"userId\":\"usr-8899\"");
        assertThat(output).contains("\"userRole\":\"RECRUITER\"");
        assertThat(output).contains("\"httpMethod\":\"POST\"");
        assertThat(output).contains("\"apiEndpoint\":\"/api/v1/audit/events\"");
        assertThat(output).contains("\"httpStatus\":\"201\"");
        assertThat(output).contains("\"executionDurationMs\":\"15\"");
        assertThat(output).contains("\"message\":\"Test structured event processed\"");
    }
}
