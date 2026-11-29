package com.handigital.talenthiring.jobservice.filter;

import com.handigital.talenthiring.jobservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.jobservice.security.JwtService;
import com.handigital.talenthiring.jobservice.security.TestJwtIssuer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class MdcLoggingFilterTest {

    private MdcLoggingFilter mdcLoggingFilter;
    private JwtAuthenticationFilter jwtAuthenticationFilter;
    private JwtService jwtService;

    @BeforeEach
    void setUp() throws Exception {
        MDC.clear();
        SecurityContextHolder.clearContext();
        mdcLoggingFilter = new MdcLoggingFilter();
        jwtService = new JwtService(loadPublicKey());
        jwtAuthenticationFilter = new JwtAuthenticationFilter(jwtService);
    }

    private PublicKey loadPublicKey() throws Exception {
        try (InputStream inputStream =
                     getClass().getClassLoader().getResourceAsStream("keys/public_key.pem")) {
            String pem = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] decoded = Base64.getDecoder().decode(pem);
            X509EncodedKeySpec keySpec = new X509EncodedKeySpec(decoded);
            return KeyFactory.getInstance("RSA").generatePublic(keySpec);
        }
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void unauthenticatedRequest_withSpoofedTenantHeader_neverPopulatesTenantIdInMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/jobs");
        request.addHeader("X-Tenant-Id", "attacker-injected-tenant");
        request.addHeader("X-Correlation-Id", "client-trace-123");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> capturedTenantId = new AtomicReference<>();
        AtomicReference<String> capturedCorrelationId = new AtomicReference<>();
        AtomicReference<String> capturedHttpMethod = new AtomicReference<>();
        AtomicReference<String> capturedApiEndpoint = new AtomicReference<>();

        FilterChain chain = (req, res) -> {
            capturedTenantId.set(MDC.get("tenantId"));
            capturedCorrelationId.set(MDC.get("correlationId"));
            capturedHttpMethod.set(MDC.get("httpMethod"));
            capturedApiEndpoint.set(MDC.get("apiEndpoint"));
            ((HttpServletResponse) res).setStatus(200);
        };

        mdcLoggingFilter.doFilter(request, response, chain);

        // Untrusted header MUST NOT be populated into MDC
        assertThat(capturedTenantId.get()).isNull();
        assertThat(capturedCorrelationId.get()).isEqualTo("client-trace-123");
        assertThat(capturedHttpMethod.get()).isEqualTo("GET");
        assertThat(capturedApiEndpoint.get()).isEqualTo("/api/v1/jobs");
        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo("client-trace-123");

        // MDC MUST be completely cleared after request completion (no thread-local leak)
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void authenticatedRequest_populatesTenantIdFromVerifiedJwt_notFromSpoofedHeader() throws Exception {
        String token = TestJwtIssuer.accessToken(101, "recruiter1", "RECRUITER", "legit-tenant-alpha", Set.of("job.view"));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/jobs");
        request.addHeader("Authorization", "Bearer " + token);
        request.addHeader("X-Tenant-Id", "spoofed-attacker-tenant");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> capturedTenantId = new AtomicReference<>();
        AtomicReference<String> capturedUserId = new AtomicReference<>();
        AtomicReference<String> capturedUserRole = new AtomicReference<>();

        // Compose filter chain: MdcLoggingFilter -> JwtAuthenticationFilter -> Controller target
        FilterChain innerChain = (req, res) -> {
            capturedTenantId.set(MDC.get("tenantId"));
            capturedUserId.set(MDC.get("userId"));
            capturedUserRole.set(MDC.get("userRole"));
            ((HttpServletResponse) res).setStatus(200);
        };

        FilterChain chain = (req, res) -> {
            try {
                jwtAuthenticationFilter.doFilter(req, res, innerChain);
            } catch (ServletException e) {
                throw new RuntimeException(e);
            }
        };

        mdcLoggingFilter.doFilter(request, response, chain);

        // Tenant MUST match verified JWT, never the spoofed header
        assertThat(capturedTenantId.get()).isEqualTo("legit-tenant-alpha");
        assertThat(capturedUserId.get()).isEqualTo("101");
        assertThat(capturedUserRole.get()).isEqualTo("RECRUITER");

        // MDC MUST be completely cleaned up on thread exit
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }

    @Test
    void missingCorrelationId_generatesValidUuid_andEchoesInResponse() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/jobs");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> capturedCorrelationId = new AtomicReference<>();

        FilterChain chain = (req, res) -> {
            capturedCorrelationId.set(MDC.get("correlationId"));
            ((HttpServletResponse) res).setStatus(200);
        };

        mdcLoggingFilter.doFilter(request, response, chain);

        assertThat(capturedCorrelationId.get()).isNotNull().isNotBlank();
        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo(capturedCorrelationId.get());
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
    }
}
