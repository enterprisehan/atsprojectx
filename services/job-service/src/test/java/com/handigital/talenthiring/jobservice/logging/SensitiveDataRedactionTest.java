package com.handigital.talenthiring.jobservice.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.handigital.talenthiring.jobservice.exception.GlobalExceptionHandler;
import com.handigital.talenthiring.jobservice.filter.MdcLoggingFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.MethodParameter;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SensitiveDataRedactionTest {

    private ListAppender<ILoggingEvent> listAppender;
    private Logger rootLogger;
    private Level originalLevel;
    private MdcLoggingFilter mdcLoggingFilter;
    private GlobalExceptionHandler exceptionHandler;

    @BeforeEach
    void setUp() {
        MDC.clear();
        mdcLoggingFilter = new MdcLoggingFilter();
        exceptionHandler = new GlobalExceptionHandler();

        rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        originalLevel = rootLogger.getLevel();
        rootLogger.setLevel(Level.DEBUG);

        listAppender = new ListAppender<>();
        listAppender.start();
        rootLogger.addAppender(listAppender);
    }

    @AfterEach
    void tearDown() {
        rootLogger.detachAppender(listAppender);
        rootLogger.setLevel(originalLevel);
        listAppender.stop();
        MDC.clear();
    }

    @Test
    void requestWithSensitiveBearerTokenAndCookie_neverExposesTokenValuesInLogsOrMdc() throws Exception {
        String sensitiveBearer = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.sensitive-secret-token-payload-xyz";
        String sensitiveCookie = "secret-session-cookie-val-987654321";
        String sensitivePassword = "SuperSecretPassword123!";

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/jobs");
        request.addHeader("Authorization", "Bearer " + sensitiveBearer);
        request.addHeader("X-Correlation-Id", "trace-redaction-001");
        request.setCookies(new Cookie("auth_access", sensitiveCookie));
        request.setContent(("{\"title\":\"Engineer\",\"password\":\"" + sensitivePassword + "\"}").getBytes());

        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain filterChain = (req, res) -> {
            org.slf4j.Logger logger = LoggerFactory.getLogger(SensitiveDataRedactionTest.class);
            logger.info("Executing job creation logic for correlationId: {}", MDC.get("correlationId"));
            ((HttpServletResponse) res).setStatus(200);
        };

        mdcLoggingFilter.doFilter(request, response, filterChain);

        // Verify emitted logs
        assertThat(loggedEvents()).isNotEmpty();
        for (ILoggingEvent event : loggedEvents()) {
            String formattedMessage = event.getFormattedMessage();
            assertThat(formattedMessage)
                    .doesNotContain(sensitiveBearer)
                    .doesNotContain(sensitiveCookie)
                    .doesNotContain(sensitivePassword);
        }

        // Verify MDC context never stored sensitive tokens
        assertThat(MDC.get("Authorization")).isNull();
        assertThat(MDC.get("token")).isNull();
        assertThat(MDC.get("password")).isNull();
        assertThat(MDC.get("cookie")).isNull();

        // Verify diagnostic headers and response status
        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo("trace-redaction-001");
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void exceptionHandling_doesNotExposeSensitiveTokensOrPasswordsInEmittedLogs() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/jobs/secret-endpoint");
        String unloggedDetail = "marker-internal-forbidden-detail-xyz";
        AccessDeniedException ex = new AccessDeniedException("Access denied for payload: " + unloggedDetail);

        exceptionHandler.handleAccessDenied(ex, request);

        // GlobalExceptionHandler handleAccessDenied does not log the sensitive message
        for (ILoggingEvent event : loggedEvents()) {
            assertThat(event.getFormattedMessage()).doesNotContain(unloggedDetail);
        }
    }

    @Test
    void logbackConfiguration_explicitlySuppressesWebClientDebugPayloadDumps() throws Exception {
        try (InputStream is = getClass().getClassLoader().getResourceAsStream("logback-spring.xml")) {
            assertThat(is).isNotNull();
            String xml = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            assertThat(xml).contains("<logger name=\"org.springframework.web.client\" level=\"INFO\"/>");
            assertThat(xml).contains("<logger name=\"org.apache.hc\" level=\"INFO\"/>");
        }
    }

    private void dummyMethod(String param) {}

    /**
     * A snapshot of everything logged so far. The appender sits on the root
     * logger, so in the full suite background threads left by other tests'
     * Spring contexts (Eureka heartbeats, schedulers, Hikari) append to its
     * plain ArrayList while a test iterates it, which threw
     * ConcurrentModificationException. AppenderBase.doAppend is synchronized on
     * the appender, so copying under the same lock is consistent. Events from
     * every thread are still checked.
     */
    private List<ILoggingEvent> loggedEvents() {
        synchronized (listAppender) {
            return List.copyOf(listAppender.list);
        }
    }

    @Test
    void validationException_methodArgumentNotValid_doesNotExposeRejectedSensitiveValueInResponseOrLogs() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/jobs");
        String sensitiveFieldValue = "sensitive-api-token-value-99999";

        MethodParameter methodParam = new MethodParameter(SensitiveDataRedactionTest.class.getDeclaredMethod("dummyMethod", String.class), 0);
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "jobRequest");
        bindingResult.addError(new FieldError("jobRequest", "authToken", sensitiveFieldValue, false, null, null, "Authentication token format is invalid"));

        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(methodParam, bindingResult);
        var response = exceptionHandler.handleValidation(ex, request);

        // Verify HTTP response contains field error message, but never the rejected sensitive value
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getDetails()).containsExactly("Authentication token format is invalid");
        assertThat(response.getBody().toString()).doesNotContain(sensitiveFieldValue);

        // Verify emitted logs contain no log events exposing the rejected sensitive value
        for (ILoggingEvent event : loggedEvents()) {
            assertThat(event.getFormattedMessage()).doesNotContain(sensitiveFieldValue);
        }
    }

    @Test
    void validationException_typeMismatch_doesNotExposeSensitiveParameterValueInResponseOrLogs() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/jobs");
        String sensitiveQueryValue = "secret-client-credential-abcde";

        MethodParameter methodParam = new MethodParameter(SensitiveDataRedactionTest.class.getDeclaredMethod("dummyMethod", String.class), 0);
        MethodArgumentTypeMismatchException ex = new MethodArgumentTypeMismatchException(
                sensitiveQueryValue, Long.class, "jobId", methodParam, new IllegalArgumentException("Type conversion failed"));

        var response = exceptionHandler.handleTypeMismatch(ex, request);

        // Verify HTTP response contains parameter name but never the sensitive value
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("Invalid value for parameter 'jobId'");
        assertThat(response.getBody().toString()).doesNotContain(sensitiveQueryValue);

        // Verify emitted logs contain no log events exposing the sensitive value
        for (ILoggingEvent event : loggedEvents()) {
            assertThat(event.getFormattedMessage()).doesNotContain(sensitiveQueryValue);
        }
    }

    @Test
    void validationException_unreadableBody_doesNotExposeMalformedSensitiveContentInResponseOrLogs() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/jobs");
        String sensitiveMalformedJson = "{\"password\": \"SensitivePasswordValue987!\", [malformed";

        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "JSON parse error at: " + sensitiveMalformedJson, (Throwable) null, null);

        var response = exceptionHandler.handleUnreadableBody(ex, request);

        // Verify HTTP response returns generic error message without echoing malformed body
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getMessage()).isEqualTo("Request body is missing or malformed");
        assertThat(response.getBody().toString()).doesNotContain("SensitivePasswordValue987!");

        // Verify emitted logs contain no log events exposing the malformed payload
        for (ILoggingEvent event : loggedEvents()) {
            assertThat(event.getFormattedMessage()).doesNotContain("SensitivePasswordValue987!");
        }
    }
}
