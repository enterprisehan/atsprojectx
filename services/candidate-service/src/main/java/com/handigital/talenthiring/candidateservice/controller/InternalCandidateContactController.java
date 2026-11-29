package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.repository.CandidateRepository;
import com.handigital.talenthiring.candidateservice.security.ServicePrincipal;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The contact details candidate-account provisioning needs, for Application
 * Service only (InternalSecurityConfig: an Application Service token with
 * scope candidate.account-contact:read). Returns ONLY candidateId, name and
 * email — never the profile. The tenant comes from the service token alone; a
 * candidate in another tenant, or none at all, is the same 404. No response
 * content is logged.
 */
@RestController
public class InternalCandidateContactController {

    public static final String ACCOUNT_CONTACT_PATH = "/internal/v1/candidates/{candidateId}/account-contact";

    public record AccountContact(Integer candidateId, String name, String email) {

        @Override
        public String toString() {
            return "AccountContact[candidateId=" + candidateId + ", name and email redacted]";
        }
    }

    private final CandidateRepository candidateRepository;

    public InternalCandidateContactController(CandidateRepository candidateRepository) {
        this.candidateRepository = candidateRepository;
    }

    @GetMapping(ACCOUNT_CONTACT_PATH)
    public ResponseEntity<?> accountContact(@AuthenticationPrincipal ServicePrincipal caller,
                                            @PathVariable Integer candidateId) {
        if (caller == null) {
            throw new InsufficientAuthenticationException("Not authenticated.");
        }
        return candidateRepository.findByIdAndTenantId(candidateId, caller.tenantId())
                .<ResponseEntity<?>>map(candidate -> ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .body(contact(candidate)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("error", "CANDIDATE_NOT_FOUND")));
    }

    private static AccountContact contact(Candidate candidate) {
        return new AccountContact(candidate.getId(), candidate.getName(), candidate.getEmail());
    }
}
