package com.handigital.talenthiring.authservice.permissions;

import java.util.Set;

/**
 * Permission action constants. Direct, verbatim port of Python's {@code Perm}
 * (app/permissions/roles.py) — these strings are not invented, they are copied
 * from the reference implementation so the RBAC surface matches exactly.
 */
public final class Perm {

    private Perm() {
    }

    public static final String JOB_MANAGE = "job.manage";
    public static final String JOB_APPROVE = "job.approve";
    public static final String CAND_CREATE = "candidate.create";
    public static final String CAND_EDIT = "candidate.edit";
    public static final String CAND_DELETE = "candidate.delete";
    public static final String CAND_MOVE = "candidate.move";
    public static final String CAND_VIEW = "candidate.view";
    public static final String CAND_SCREEN = "candidate.screen";
    public static final String CAND_NEGOTIATE = "candidate.negotiate";
    public static final String OFFER_VIEW = "offer.view";
    public static final String OFFER_MANAGE = "offer.manage";
    public static final String RATECARD_VIEW = "ratecard.view";
    public static final String RATECARD_MANAGE = "ratecard.manage";
    public static final String CAND_HM_REVIEW = "candidate.hm_review";
    public static final String INTERVIEW_SCHEDULE = "interview.schedule";
    public static final String INTERVIEW_FEEDBACK = "interview.feedback";
    public static final String USER_MANAGE = "user.manage";
    public static final String ANALYTICS_VIEW = "analytics.view";
    public static final String AUDIT_VIEW = "audit.view";
    public static final String BULK_MANAGE = "bulk.manage";
    public static final String CAND_PORTAL_VIEW = "candidate_portal.view";

    /** Every permission constant above — the admin-tier permission set. */
    public static final Set<String> ALL = Set.of(
            JOB_MANAGE, JOB_APPROVE, CAND_CREATE, CAND_EDIT, CAND_DELETE,
            CAND_MOVE, CAND_VIEW, OFFER_VIEW, OFFER_MANAGE,
            RATECARD_VIEW, RATECARD_MANAGE, CAND_HM_REVIEW,
            CAND_SCREEN, CAND_NEGOTIATE,
            INTERVIEW_SCHEDULE, INTERVIEW_FEEDBACK,
            USER_MANAGE, ANALYTICS_VIEW, AUDIT_VIEW, BULK_MANAGE,
            CAND_PORTAL_VIEW
    );
}
