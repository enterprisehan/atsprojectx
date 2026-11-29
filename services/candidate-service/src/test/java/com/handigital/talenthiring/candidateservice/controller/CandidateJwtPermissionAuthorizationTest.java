package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.config.SecurityConfig;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.exception.CandidateNotFoundException;
import com.handigital.talenthiring.candidateservice.mapper.CandidateDtoMapper;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.candidateservice.security.JwtService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Proves Candidate Service now authorizes purely off the JWT's
 * {@code permissions} claim (as surfaced on
 * {@link AuthenticatedUser#permissions()})
 * rather than a hard-coded {@code userType} table. Test names below are
 * labeled with the case letters from the RBAC-unification task.
 */
@WebMvcTest(CandidateController.class)
@Import({ SecurityConfig.class, JwtAuthenticationFilter.class, CandidateDtoMapper.class,
                com.handigital.talenthiring.candidateservice.security.CurrentRequestTokenResolver.class })
class CandidateJwtPermissionAuthorizationTest {

        @Autowired
        private MockMvc mockMvc;

        @MockitoBean
        private CandidateService candidateService;

        @MockitoBean
        private com.handigital.talenthiring.candidateservice.service.CandidateResumeMigrationService resumeMigrationService;

        @MockitoBean
        private JwtService jwtService;

        private static final String TENANT_A = "tenant-a";
        private static final String TENANT_B = "tenant-b";

        private Candidate candidateIn(String tenantId) {
                Candidate candidate = new Candidate();
                candidate.setId(1);
                candidate.setTenantId(tenantId);
                candidate.setName("Test Candidate");
                candidate.setEmail("test@example.com");
                return candidate;
        }

        // -------------------------------------------------------------------
        // CASE A — JWT contains candidate.view -> GET candidate -> 200
        // -------------------------------------------------------------------
        @Test
        @DisplayName("CASE A: JWT permissions contains candidate.view -> GET returns 200")
        void caseA_jwtHasCandidateView_getReturns200() throws Exception {
                String token = "token-a";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "user1", "employee", TENANT_A,
                                                Set.of("candidate.view")));
                when(candidateService.getById(1, TENANT_A)).thenReturn(candidateIn(TENANT_A));

                mockMvc.perform(get("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A))
                                .andExpect(status().isOk());

                verify(candidateService).getById(1, TENANT_A);
        }

        // -------------------------------------------------------------------
        // CASE B — JWT does not contain candidate.view -> GET candidate -> 403
        // -------------------------------------------------------------------
        @Test
        @DisplayName("CASE B: JWT permissions omits candidate.view -> GET returns 403")
        void caseB_jwtLacksCandidateView_getReturns403() throws Exception {
                String token = "token-b";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "user1", "recruiter", TENANT_A,
                                                Set.of("candidate.edit")));

                mockMvc.perform(get("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A))
                                .andExpect(status().isForbidden());

                verify(candidateService, never()).getById(any(), any());
        }

        // -------------------------------------------------------------------
        // CASE C — JWT contains candidate.create -> create allowed
        // -------------------------------------------------------------------
        @Test
        @DisplayName("CASE C: JWT permissions contains candidate.create -> POST returns 201")
        void caseC_jwtHasCandidateCreate_postReturns201() throws Exception {
                String token = "token-c";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "user1", "employee", TENANT_A,
                                                Set.of("candidate.create")));
                when(candidateService.create(any(), any(), any())).thenReturn(candidateIn(TENANT_A));

                mockMvc.perform(post("/api/v1/candidates")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Test\",\"email\":\"test@example.com\",\"mobile\":\"9999999999\",\"client\":\"Client\"}"))
                                .andExpect(status().isCreated());

                verify(candidateService).create(any(), any(), any());
        }

        // -------------------------------------------------------------------
        // CASE D — JWT contains candidate.edit -> update allowed
        // -------------------------------------------------------------------
        @Test
        @DisplayName("CASE D: JWT permissions contains candidate.edit -> PUT returns 200")
        void caseD_jwtHasCandidateEdit_putReturns200() throws Exception {
                String token = "token-d";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "user1", "employee", TENANT_A,
                                                Set.of("candidate.edit")));
                when(candidateService.getById(1, TENANT_A)).thenReturn(candidateIn(TENANT_A));
                when(candidateService.update(any(), org.mockito.ArgumentMatchers.eq(TENANT_A), any(), any()))
                                .thenReturn(candidateIn(TENANT_A));

                mockMvc.perform(put("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Updated\"}"))
                                .andExpect(status().isOk());

                verify(candidateService).update(any(), org.mockito.ArgumentMatchers.eq(TENANT_A), any(), any());
        }

        // -------------------------------------------------------------------
        // CASE F — userType says management, but permissions omits candidate.view
        // -> MUST be denied. Proves userType no longer grants anything implicitly.
        // -------------------------------------------------------------------
        @Test
        @DisplayName("CASE F: userType=management but permissions lacks candidate.view -> GET returns 403")
        void caseF_managementUserTypeWithoutCandidateViewPermission_getReturns403() throws Exception {
                String token = "token-f";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "manager1", "management", TENANT_A,
                                                Set.of("candidate.edit")));

                mockMvc.perform(get("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A))
                                .andExpect(status().isForbidden());

                verify(candidateService, never()).getById(any(), any());
        }

        // -------------------------------------------------------------------
        // CASE G — userType says employee, but permissions explicitly contains
        // candidate.view -> MUST be allowed. Proves tenant-customized roles work.
        // -------------------------------------------------------------------
        @Test
        @DisplayName("CASE G: userType=employee but permissions contains candidate.view -> GET returns 200")
        void caseG_employeeUserTypeWithCandidateViewPermission_getReturns200() throws Exception {
                String token = "token-g";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "emp1", "employee", TENANT_A,
                                                Set.of("candidate.view")));
                when(candidateService.getById(1, TENANT_A)).thenReturn(candidateIn(TENANT_A));

                mockMvc.perform(get("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A))
                                .andExpect(status().isOk());

                verify(candidateService).getById(1, TENANT_A);
        }

        // -------------------------------------------------------------------
        // CASE H — cross-tenant candidate -> still 404 (tenant isolation is
        // untouched by the permission-source change).
        // -------------------------------------------------------------------
        @Test
        @DisplayName("CASE H: candidate.view granted but candidate belongs to another tenant -> GET returns 404")
        void caseH_crossTenantCandidate_getReturns404() throws Exception {
                String token = "token-h";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "user1", "employee", TENANT_A,
                                                Set.of("candidate.view")));
                when(candidateService.getById(1, TENANT_A))
                                .thenThrow(new CandidateNotFoundException("Candidate not found: 1"));

                mockMvc.perform(get("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A))
                                .andExpect(status().isNotFound());
        }

        // -------------------------------------------------------------------
        // Delete no longer additionally requires userType == "management": the
        // RBAC migration removed that SpEL clause from @PreAuthorize because it
        // was itself a userType-based authorization decision. candidate.delete
        // alone (as granted by the JWT permissions claim) is now sufficient —
        // this is exactly the kind of minimal compatibility change the
        // migration required, so it is covered here explicitly.
        // -------------------------------------------------------------------
        @Test
        @DisplayName("DELETE: candidate.delete permission is sufficient regardless of userType")
        void delete_nonManagementUserTypeWithCandidateDeletePermission_returns204() throws Exception {
                String token = "token-delete";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "hradmin1", "hr_admin", TENANT_A,
                                                Set.of("candidate.delete")));
                doNothing().when(candidateService).delete(eq(1), eq(TENANT_A), eq("hradmin1"), any());

                mockMvc.perform(delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A))
                                .andExpect(status().isNoContent());

                verify(candidateService).delete(eq(1), eq(TENANT_A), eq("hradmin1"), any());
        }

        @Test
        @DisplayName("DELETE: candidate.delete missing -> denied even for userType=management")
        void delete_managementUserTypeWithoutCandidateDeletePermission_returns403() throws Exception {
                String token = "token-delete-denied";
                when(jwtService.validateAndExtractUser(token))
                                .thenReturn(new AuthenticatedUser(1, "manager1", "management", TENANT_A,
                                                Set.of("candidate.view")));

                mockMvc.perform(delete("/api/v1/candidates/1")
                                .header("Authorization", "Bearer " + token)
                                .header("X-Tenant-ID", TENANT_A))
                                .andExpect(status().isForbidden());

                verify(candidateService, never()).delete(any(), any(), any(), any());
        }

        // -------------------------------------------------------------------
        // CASE I — missing JWT -> 401
        // -------------------------------------------------------------------
        @Test
        @DisplayName("CASE I: no JWT -> GET returns 401")
        void caseI_missingJwt_getReturns401() throws Exception {
                mockMvc.perform(get("/api/v1/candidates/1"))
                                .andExpect(status().isUnauthorized());

                verify(candidateService, never()).getById(any(), any());
        }
}
