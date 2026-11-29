package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.AuthServiceClient;
import com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory;
import com.handigital.talenthiring.interviewservice.entity.InterviewAttendee;
import com.handigital.talenthiring.interviewservice.repository.InterviewAttendeeRepository;
import com.handigital.talenthiring.interviewservice.security.AuthenticatedUser;
import com.handigital.talenthiring.interviewservice.security.CurrentRequestTokenResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Decides whether a caller's email may count for an attendee row with no user ID.
 * It may only once auth-service confirms, with the caller's own token, that the
 * email belongs to exactly one active staff account in the caller's tenant, and
 * that account is the caller. Rows with a stored user ID never come here.
 */
@Component
public class UnboundAttendeeConfirmation {

    private static final Logger log = LoggerFactory.getLogger(UnboundAttendeeConfirmation.class);

    public enum Outcome { CONFIRMED, REFUSED, UNAVAILABLE }

    private final InterviewAttendeeRepository attendeeRepository;
    private final AuthServiceClient authServiceClient;
    private final CurrentRequestTokenResolver tokenResolver;

    public UnboundAttendeeConfirmation(InterviewAttendeeRepository attendeeRepository,
                                       AuthServiceClient authServiceClient,
                                       CurrentRequestTokenResolver tokenResolver) {
        this.attendeeRepository = attendeeRepository;
        this.authServiceClient = authServiceClient;
        this.tokenResolver = tokenResolver;
    }

    public Outcome confirm(AuthenticatedUser actor) {
        String email = InterviewAttendee.normalizeEmail(actor.email());
        String bearer = tokenResolver.currentBearerToken().orElse(null);
        if (email == null || email.isEmpty() || bearer == null) {
            return Outcome.REFUSED;
        }
        AttendeeDirectory directory = authServiceClient.resolveAttendeeUserIds(bearer);
        if (!directory.available()) {
            return Outcome.UNAVAILABLE;
        }
        return !directory.isAmbiguous(email) && actor.userId().equals(directory.userIdFor(email))
                ? Outcome.CONFIRMED
                : Outcome.REFUSED;
    }

    /**
     * The email the list query may match unbound rows with, or null to match by
     * user ID only. Most callers have no matching unbound row, and cost one indexed
     * query. An auth-service failure hides unbound rows; rows with a stored user ID
     * are unaffected.
     */
    public String confirmedEmailForListing(AuthenticatedUser actor) {
        String email = InterviewAttendee.normalizeEmail(actor.email());
        if (email == null || email.isEmpty()
                || !attendeeRepository.existsByTenantIdAndEmailAndUserIdIsNull(actor.tenantId(), email)) {
            return null;
        }
        Outcome outcome = confirm(actor);
        if (outcome == Outcome.UNAVAILABLE) {
            log.warn("Identity of user {} could not be confirmed; their unbound attendee rows are hidden from this list.",
                    actor.userId());
        }
        return outcome == Outcome.CONFIRMED ? email : null;
    }
}
