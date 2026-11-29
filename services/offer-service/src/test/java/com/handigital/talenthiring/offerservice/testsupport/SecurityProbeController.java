package com.handigital.talenthiring.offerservice.testsupport;

import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Test-only endpoints (src/test, never packaged) that let the foundation tests
 * observe the security filter chain before any Offer business API exists.
 * Mapped under the protected /api/v1/offers prefix on purpose.
 */
@RestController
public class SecurityProbeController {

    public static final String WHOAMI_PATH = "/api/v1/offers/_security-probe/whoami";
    public static final String RESTRICTED_PATH = "/api/v1/offers/_security-probe/restricted";
    public static final String RESTRICTED_PERMISSION = "offer.approve";

    @GetMapping(WHOAMI_PATH)
    public Map<String, Object> whoami(Authentication authentication) {
        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("userId", user.userId());
        body.put("username", user.username());
        body.put("tenantId", user.tenantId());
        body.put("userType", user.userType());
        body.put("permissions", user.permissions());
        body.put("authorities", authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .sorted()
                .toList());
        return body;
    }

    @GetMapping(RESTRICTED_PATH)
    @PreAuthorize("hasAuthority('" + RESTRICTED_PERMISSION + "')")
    public Map<String, Object> restricted() {
        return Map.of("granted", true);
    }
}
