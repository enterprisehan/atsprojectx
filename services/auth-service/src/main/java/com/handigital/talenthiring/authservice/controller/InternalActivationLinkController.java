package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.security.ServicePrincipal;
import com.handigital.talenthiring.authservice.service.CandidateActivationLinkService;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Service-to-service only (SecurityConfig's internal chain, Notification
 * Service token with scope auth.candidate-activation-links:resolve). Never
 * part of the /api surface and never proxied by the frontend.

 * The tenant comes from the verified service token alone; the body carries
 * only the opaque reference. The response holds the transient activation URL
 * and is marked no-store; every refusal is the same 404.
 */
@RestController
public class InternalActivationLinkController {

    public static final String RESOLVE_PATH = "/internal/v1/candidate-activation-links/resolve";

    private final CandidateActivationLinkService linkService;

    public InternalActivationLinkController(CandidateActivationLinkService linkService) {
        this.linkService = linkService;
    }

    public record ResolveRequest(String linkRef) {
    }

    @PostMapping(path = RESOLVE_PATH, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> resolve(@AuthenticationPrincipal ServicePrincipal caller,
                                                       @RequestBody(required = false) ResolveRequest request) {
        if (caller == null) {
            throw new InsufficientAuthenticationException("Not authenticated.");
        }
        String linkRef = request == null ? null : request.linkRef();
        return linkService.resolve(caller.tenantId(), linkRef)
                .map(url -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("url", url)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore())
                        .body(Map.of("error", "LINK_NOT_AVAILABLE")));
    }
}
