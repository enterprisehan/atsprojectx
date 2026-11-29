package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.permissions.DefaultRoles;
import com.handigital.talenthiring.authservice.permissions.Modules;
import com.handigital.talenthiring.authservice.permissions.Perm;
import com.handigital.talenthiring.authservice.permissions.RoleView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the module→permission derivation matches Python's
 * {@code MODULE_PERMS} table (app/permissions/modules.py) exactly, and that
 * RBAC facts asserted throughout the ticket hold: admins get every permission,
 * an interviewer never gets screening/hm_review/rate_cards rights, etc.
 */
@SpringBootTest
class PermissionServiceTest {

    private static final String TENANT = "permission-service-test";

    @Autowired
    private PermissionService permissionService;

    @Test
    @Transactional
    void defaultRoles_areSeededOnFirstUse() {
        List<RoleView> roles = permissionService.listRoles(TENANT + "-seed");
        assertTrue(roles.stream().anyMatch(r -> r.name().equals("RECRUITER")));
        assertTrue(roles.stream().anyMatch(r -> r.name().equals("HIRING_MANAGER")));
        assertTrue(roles.stream().anyMatch(r -> r.name().equals("INTERVIEW_PANELIST")));
        assertTrue(roles.stream().anyMatch(r -> r.name().equals("MANAGEMENT") && r.admin()));
    }

    @Test
    @Transactional
    void adminRoles_getEveryPermission() {
        String tenant = TENANT + "-admin";
        permissionService.ensureLoaded(tenant);
        assertEquals(Perm.ALL, permissionService.permissionsFor(tenant, "MANAGEMENT"));
        assertEquals(Perm.ALL, permissionService.permissionsFor(tenant, "SYSTEM_ADMIN"));
        assertEquals(Perm.ALL, permissionService.permissionsFor(tenant, "HR_MANAGER"));
    }

    @Test
    @Transactional
    void interviewer_hasOnlyViewAndFeedback_neverSchedulingPipelineMovesScreeningOrHmReview() {
        String tenant = TENANT + "-interviewer";
        permissionService.ensureLoaded(tenant);
        var perms = permissionService.permissionsFor(tenant, "INTERVIEW_PANELIST");

        assertTrue(perms.contains(Perm.CAND_VIEW));
        assertTrue(perms.contains(Perm.INTERVIEW_FEEDBACK));

        // P1: a panelist gives feedback; scheduling and hold / drop / duplicate are not theirs.
        assertFalse(perms.contains(Perm.INTERVIEW_SCHEDULE), "interview panelist must not schedule interviews");
        assertFalse(perms.contains(Perm.CAND_MOVE), "interview panelist must not hold, drop or mark duplicate");
        assertFalse(perms.contains(Perm.CAND_SCREEN), "interview panelist must not get screening rights");
        assertFalse(perms.contains(Perm.CAND_HM_REVIEW), "interview panelist must not get hiring-manager review rights");
        assertFalse(perms.contains(Perm.RATECARD_MANAGE), "interview panelist must not get rate-card rights");
        assertFalse(perms.contains(Perm.OFFER_MANAGE), "interview panelist must not get offer-management rights");
        assertFalse(perms.contains(Perm.USER_MANAGE));
    }

    @Test
    @Transactional
    void hiringManager_getsJdApprovalButNotRateCardsOrScreening() {
        String tenant = TENANT + "-hm";
        permissionService.ensureLoaded(tenant);
        var perms = permissionService.permissionsFor(tenant, "HIRING_MANAGER");

        assertTrue(perms.contains(Perm.JOB_APPROVE));
        assertTrue(perms.contains(Perm.CAND_HM_REVIEW));
        // P1 split: the hiring manager keeps what Candidates and Calendar used to grant.
        assertTrue(perms.contains(Perm.CAND_VIEW));
        assertTrue(perms.contains(Perm.CAND_MOVE));
        assertTrue(perms.contains(Perm.INTERVIEW_SCHEDULE));
        assertTrue(perms.contains(Perm.INTERVIEW_FEEDBACK));
        assertFalse(perms.contains(Perm.RATECARD_MANAGE));
        assertFalse(perms.contains(Perm.CAND_SCREEN));
    }

    @Test
    @Transactional
    void recruiter_getsScreeningAndRateCardsButNotHmReviewOrUserManage() {
        String tenant = TENANT + "-recruiter";
        permissionService.ensureLoaded(tenant);
        var perms = permissionService.permissionsFor(tenant, "RECRUITER");

        assertTrue(perms.contains(Perm.CAND_VIEW));
        assertTrue(perms.contains(Perm.CAND_MOVE));
        assertTrue(perms.contains(Perm.CAND_SCREEN));
        assertTrue(perms.contains(Perm.CAND_CREATE));
        assertTrue(perms.contains(Perm.CAND_EDIT));
        assertTrue(perms.contains(Perm.BULK_MANAGE));
        assertTrue(perms.contains(Perm.RATECARD_VIEW));
        assertTrue(perms.contains(Perm.RATECARD_MANAGE));
        assertTrue(perms.contains(Perm.OFFER_VIEW));
        assertTrue(perms.contains(Perm.OFFER_MANAGE));
        assertTrue(perms.contains(Perm.CAND_NEGOTIATE));
        assertTrue(perms.contains(Perm.ANALYTICS_VIEW));
        assertTrue(perms.contains(Perm.INTERVIEW_SCHEDULE));
        assertTrue(perms.contains(Perm.INTERVIEW_FEEDBACK));

        // P1: hiring-manager decisions belong to the hiring manager, so a recruiter
        // can never approve their own candidate through this permission.
        assertFalse(perms.contains(Perm.CAND_HM_REVIEW), "recruiter must not get hiring-manager review rights");
        assertFalse(perms.contains(Perm.JOB_APPROVE), "recruiter must not get JD approval rights");
        assertFalse(perms.contains(Perm.USER_MANAGE));
        assertFalse(perms.contains(Perm.AUDIT_VIEW));
    }

    // ============================================================
    // ROLE-RENAME STANDARDIZATION
    // ============================================================

    @Test
    @Transactional
    void allSixCanonicalRoles_exist() {
        String tenant = TENANT + "-canonical-exist";
        permissionService.ensureLoaded(tenant);

        for (String canonicalName : List.of(
                "SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER",
                "RECRUITER", "HIRING_MANAGER", "INTERVIEW_PANELIST")) {
            assertTrue(permissionService.roleExists(tenant, canonicalName),
                    "expected canonical role to exist: " + canonicalName);
        }
    }

    @Test
    @Transactional
    void oldBuiltInRoleNames_areNotReturnedAsCanonicalRoles() {
        String tenant = TENANT + "-canonical-old-gone";
        List<RoleView> roles = permissionService.listRoles(tenant);

        List<String> names = roles.stream().map(RoleView::name).toList();

        for (String oldName : List.of(
                "admin", "management", "hr_admin",
                "recruiter", "hiring_manager", "interviewer")) {
            assertFalse(names.contains(oldName),
                    "old built-in role name must no longer be returned: " + oldName);
        }
    }

    @Test
    @Transactional
    void systemAdmin_hasAdminLevelPermissions() {
        String tenant = TENANT + "-system-admin";
        permissionService.ensureLoaded(tenant);

        assertTrue(permissionService.isAdmin(tenant, "SYSTEM_ADMIN"));
        assertEquals(Perm.ALL, permissionService.permissionsFor(tenant, "SYSTEM_ADMIN"));
    }

    @Test
    @Transactional
    void noDuplicateRoleDefinitions_perTenant() {
        String tenant = TENANT + "-no-duplicates";
        permissionService.ensureLoaded(tenant);
        // Seed a second time (simulates a repeated ensureLoaded call, e.g. a
        // second request for the same tenant) and confirm the role count did
        // not double.
        permissionService.ensureLoaded(tenant);

        List<RoleView> roles = permissionService.listRoles(tenant);
        List<String> names = roles.stream().map(RoleView::name).toList();

        assertEquals(6, names.stream().filter(n -> List.of(
                "SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER",
                "RECRUITER", "HIRING_MANAGER", "INTERVIEW_PANELIST").contains(n)).count());

        for (String canonicalName : List.of(
                "SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER",
                "RECRUITER", "HIRING_MANAGER", "INTERVIEW_PANELIST")) {
            assertEquals(1, names.stream().filter(canonicalName::equals).count(),
                    "expected exactly one role definition named " + canonicalName);
        }
    }

    @Test
    @Transactional
    void customRoles_areUnaffectedByBuiltInRoleRename() {
        String tenant = TENANT + "-custom-role-unaffected";
        var created = permissionService.createRole(tenant, "shift_lead", "Shift Lead", "desc",
                List.of("dashboard", "candidates"), false);

        assertEquals("shift_lead", created.name());
        assertFalse(created.builtin());
        assertTrue(permissionService.roleExists(tenant, "shift_lead"));

        List<RoleView> roles = permissionService.listRoles(tenant);
        assertTrue(roles.stream().anyMatch(r -> r.name().equals("shift_lead")));
        // The custom role coexists with, and is distinct from, every built-in
        // role (the six canonical staff roles plus CANDIDATE).
        List<String> names = roles.stream().map(RoleView::name).toList();
        for (DefaultRoles.Seed seed : DefaultRoles.SEEDS) {
            assertEquals(1, names.stream().filter(seed.name()::equals).count(),
                    "expected exactly one built-in role named " + seed.name());
        }
        assertEquals(DefaultRoles.SEEDS.size() + 1, roles.size());
    }

    @Test
    void moduleMap_splitsMovesFromCandidatesAndFeedbackFromCalendar() {
        assertEquals(java.util.Set.of(Perm.CAND_VIEW), Modules.MODULE_PERMS.get("candidates"));
        assertEquals(java.util.Set.of(Perm.CAND_MOVE), Modules.MODULE_PERMS.get("pipeline_moves"));
        assertEquals(java.util.Set.of(Perm.INTERVIEW_SCHEDULE), Modules.MODULE_PERMS.get("calendar"));
        assertEquals(java.util.Set.of(Perm.INTERVIEW_FEEDBACK), Modules.MODULE_PERMS.get("interview_feedback"));
    }

    @Test
    void newModules_areSelectablePermissionGroups_notSidebarPages() {
        for (String key : List.of("pipeline_moves", "interview_feedback")) {
            var module = Modules.CATALOG.stream().filter(m -> m.key().equals(key)).findFirst().orElseThrow();
            assertFalse(module.nav(), key + " must not add a sidebar page");
            assertTrue(Modules.ALL_MODULE_KEYS.contains(key), key + " must survive cleanModules on role save");
        }
    }

    @Test
    @Transactional
    void customRole_savedWithTheNewGroups_keepsMovesAndFeedback() {
        String tenant = TENANT + "-custom-split";
        var created = permissionService.createRole(tenant, "coordinator", "Coordinator", "desc",
                List.of("dashboard", "candidates", "pipeline_moves", "calendar", "interview_feedback"), false);

        var perms = permissionService.permissionsFor(tenant, created.name());
        assertTrue(perms.containsAll(java.util.Set.of(
                Perm.CAND_VIEW, Perm.CAND_MOVE, Perm.INTERVIEW_SCHEDULE, Perm.INTERVIEW_FEEDBACK)));
    }

    @Test
    @Transactional
    void customRole_withCandidatesOnly_nowViewsWithoutMoving() {
        String tenant = TENANT + "-custom-view-only";
        var created = permissionService.createRole(tenant, "viewer", "Viewer", "desc",
                List.of("dashboard", "candidates"), false);

        var perms = permissionService.permissionsFor(tenant, created.name());
        assertTrue(perms.contains(Perm.CAND_VIEW));
        assertFalse(perms.contains(Perm.CAND_MOVE));
    }

    @Test
    @Transactional
    void unknownRole_getsNoPermissions_failsClosed() {
        String tenant = TENANT + "-unknown";
        permissionService.ensureLoaded(tenant);
        assertTrue(permissionService.permissionsFor(tenant, "made_up_role").isEmpty());
        assertFalse(permissionService.isAdmin(tenant, "made_up_role"));
    }

    @Test
    @Transactional
    void roles_areIsolatedPerTenant() {
        String tenantA = TENANT + "-isoA";
        String tenantB = TENANT + "-isoB";

        var created = permissionService.createRole(tenantA, "shift_lead", "Shift Lead", "desc",
                List.of("dashboard", "candidates"), false);
        assertEquals("shift_lead", created.name());

        assertFalse(permissionService.roleExists(tenantB, "shift_lead"),
                "a role created for tenant A must not be visible to tenant B");
    }
}
