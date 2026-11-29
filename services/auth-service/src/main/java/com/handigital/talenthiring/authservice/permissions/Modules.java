package com.handigital.talenthiring.authservice.permissions;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Module catalog + module→permission mapping, ported from Python's
 * {@code app/permissions/modules.py}.
 *
 * <p><b>Deliberate divergence from Python (P1, migration V10):</b> Candidates
 * grants only {@code candidate.view} and Calendar only
 * {@code interview.schedule}; {@code candidate.move} and
 * {@code interview.feedback} live in the {@code pipeline_moves} and
 * {@code interview_feedback} groups. Do not copy Python's combined grants back:
 * that would give Interview Panelists scheduling and hold / drop / duplicate
 * rights again. Everything else matches Python.
 */
public final class Modules {

    private Modules() {
    }

    public static final List<Module> CATALOG = List.of(
            new Module("dashboard", "Dashboard", "Overview & KPIs"),
            new Module("requirements", "Requirements", "Job requisitions"),
            new Module("candidates", "Candidates", "Pipeline & profiles"),
            new Module("add_candidate", "Add Candidate", "Create candidates"),
            new Module("rate_cards", "Rate Cards", "Commercial terms for selected candidates"),
            new Module("profile_analysis", "Profile Analysis", "AI résumé match"),
            new Module("analytics", "Analytics", "Reports & funnel"),
            new Module("calendar", "Calendar", "Interview scheduling"),
            new Module("users", "Users & Roles", "Manage staff & roles"),
            new Module("audit", "Audit Log", "Activity trail"),
            new Module("candidate_portal", "Candidate Portal", "Public careers"),
            // Permission groups, not sidebar pages (nav=false) — see Python's comment:
            // Recruiter, Hiring Manager and Interviewer all need the Candidates page, but
            // must not all get the screening / hiring-manager decisions that used to ride
            // along with it.
            new Module("screening", "Screening Decisions",
                    "Shortlist or reject a candidate at recruiter screening", false),
            new Module("hm_review", "Hiring Manager Decisions",
                    "Approve, reject or return a candidate at the hiring-manager gate", false),
            new Module("jd_approval", "JD Approval",
                    "Approve or request changes on a requisition's job description", false),
            // P1: the two grants that used to ride along with Candidates and
            // Calendar. Split out so an Interview Panelist can see candidates and
            // give feedback without being able to schedule interviews or put a
            // candidate on hold, drop them or mark them duplicate (V10).
            new Module("pipeline_moves", "Pipeline Moves",
                    "Put a candidate on hold, drop them, mark them duplicate or resume them", false),
            new Module("interview_feedback", "Interview Feedback",
                    "Give feedback on interviews you are a panelist on", false)
    );

    public static final List<String> ALL_MODULE_KEYS = CATALOG.stream().map(Module::key).toList();

    /** Permissions each module grants to a NON-admin role. */
    public static final Map<String, Set<String>> MODULE_PERMS = buildModulePerms();

    private static Map<String, Set<String>> buildModulePerms() {
        Map<String, Set<String>> m = new LinkedHashMap<>();
        m.put("requirements", Set.of());
        // candidate.move moved to pipeline_moves (P1, V10): viewing candidates no
        // longer implies hold / drop / duplicate.
        m.put("candidates", Set.of(Perm.CAND_VIEW));
        m.put("pipeline_moves", Set.of(Perm.CAND_MOVE));
        m.put("screening", Set.of(Perm.CAND_SCREEN));
        m.put("hm_review", Set.of(Perm.CAND_HM_REVIEW));
        m.put("jd_approval", Set.of(Perm.JOB_APPROVE));
        m.put("add_candidate", Set.of(Perm.CAND_CREATE, Perm.CAND_EDIT, Perm.BULK_MANAGE));
        m.put("rate_cards", Set.of(
                Perm.RATECARD_VIEW, Perm.RATECARD_MANAGE, Perm.CAND_VIEW,
                Perm.OFFER_VIEW, Perm.OFFER_MANAGE, Perm.CAND_NEGOTIATE));
        m.put("profile_analysis", Set.of(Perm.CAND_VIEW, Perm.CAND_CREATE));
        m.put("analytics", Set.of(Perm.ANALYTICS_VIEW));
        // interview.feedback moved to interview_feedback (P1, V10): giving
        // feedback no longer implies scheduling interviews.
        m.put("calendar", Set.of(Perm.INTERVIEW_SCHEDULE));
        m.put("interview_feedback", Set.of(Perm.INTERVIEW_FEEDBACK));
        m.put("users", Set.of(Perm.USER_MANAGE));
        m.put("audit", Set.of(Perm.AUDIT_VIEW));
        m.put("candidate_portal", Set.of(Perm.CAND_PORTAL_VIEW));
        return Map.copyOf(m);
    }

    /** Admin roles get every permission — mirrors Python's {@code ALL_PERMS}. */
    public static final Set<String> ALL_PERMS = Perm.ALL;

    /** Compute the effective permission set for a role from its modules. */
    public static Set<String> derivePermissions(List<String> modules, boolean isAdmin) {
        if (isAdmin) {
            return Set.copyOf(ALL_PERMS);
        }
        Set<String> perms = new java.util.HashSet<>();
        if (modules != null) {
            for (String m : modules) {
                perms.addAll(MODULE_PERMS.getOrDefault(m, Set.of()));
            }
        }
        return Set.copyOf(perms);
    }
}
