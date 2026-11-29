package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.dto.CandidateJobView;
import com.handigital.talenthiring.jobservice.dto.CreateJobRequest;
import com.handigital.talenthiring.jobservice.dto.UpdateJobRequest;
import com.handigital.talenthiring.jobservice.dto.engagement.EngagementRequest;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.security.TestJwtIssuer;
import com.handigital.talenthiring.jobservice.service.JobService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * V19: tenant-scoped configurable requirement options and freelancer engagement
 * details, end to end (real security chain, real PostgreSQL). Options can never
 * be deleted, so every test works in its own random tenant.
 */
@SpringBootTest
class JobOptionsAndEngagementTest {

    private MockMvc mockMvc;
    private final JsonMapper json = new JsonMapper();
    private String tenant;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JobService jobService;

    @BeforeEach
    void setUp() {
        tenant = "t-" + UUID.randomUUID();
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    // ------------------------------------------------------------- tokens

    private Cookie admin() {
        return admin(tenant);
    }

    private static Cookie admin(String tenantId) {
        return new Cookie("auth_access", TestJwtIssuer.accessToken(1, "mgmt", "MANAGEMENT", tenantId,
                Set.of("job.manage", "candidate.view")));
    }

    private Cookie recruiter() {
        return new Cookie("auth_access", TestJwtIssuer.accessToken(5, "rec", "RECRUITER", tenant,
                Set.of("candidate.view")));
    }

    /** Holds job.manage (mis-granted) but is not a tenant-wide role: may post jobs, not manage options. */
    private Cookie nonAdminJobManager() {
        return new Cookie("auth_access", TestJwtIssuer.accessToken(6, "hm", "HIRING_MANAGER", tenant,
                Set.of("job.manage")));
    }

    private Cookie candidate() {
        return new Cookie("auth_access", TestJwtIssuer.accessToken(9, "cand", "CANDIDATE", tenant,
                Set.of("job.manage")));
    }

    // ------------------------------------------------------------ helpers

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private ResultActions options(Cookie who, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/jobs/options" + query).cookie(who));
    }

    private ResultActions createOption(Cookie who, String category, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/v1/jobs/options/" + category).cookie(who)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private ResultActions updateOption(String category, String code, Map<String, Object> body) throws Exception {
        return mockMvc.perform(put("/api/v1/jobs/options/" + category + "/" + code).cookie(admin())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private int version(String category, String code) throws Exception {
        for (JsonNode o : data(options(admin(), "?includeInactive=true&categories=" + category)).get(category)) {
            if (o.get("code").asString().equals(code)) {
                return o.get("version").asInt();
            }
        }
        throw new AssertionError("no option " + code);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static CreateJobRequest job(EmploymentType type, EngagementRequest engagement) {
        CreateJobRequest r = new CreateJobRequest();
        r.setTitle("Data Annotator");
        r.setDescription("Annotate images");
        r.setEmploymentType(type);
        r.setWorkMode(WorkMode.REMOTE);
        r.setNumberOfPositions(1);
        r.setClient("HAN Digital");
        r.setMinSalary(new BigDecimal("500"));
        r.setMaxSalary(new BigDecimal("900"));
        r.setCurrency("INR");
        r.setRequiredSkills(List.of("Labelling"));
        r.setPreferredSkills(List.of("Python"));
        r.setEngagement(engagement);
        return r;
    }

    private static EngagementRequest hourly() {
        return new EngagementRequest("HOURLY", "TIMESHEET", "PROJECT_BASED", List.of("PART_TIME_AVAILABILITY"), 20,
                "Annotate a medical imaging dataset", "10k images", List.of("Labelled dataset", "QA report"),
                List.of("98% agreement"), List.of(), LocalDate.of(2026, 12, 1), null, true,
                "4h overlap with IST", "Weekdays");
    }

    private static EngagementRequest withPricing(String pricing, String basis, Integer hours,
                                                 List<EngagementRequest.Milestone> milestones) {
        return new EngagementRequest(pricing, basis, null, List.of(), hours, "Overview", null,
                List.of("Deliverable"), List.of(), milestones, LocalDate.of(2026, 12, 1),
                LocalDate.of(2027, 3, 31), false, null, null);
    }

    private ResultActions postJob(Cookie who, CreateJobRequest request) throws Exception {
        return mockMvc.perform(post("/api/v1/jobs").cookie(who)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request)));
    }

    private String createJob(CreateJobRequest request) throws Exception {
        String body = postJob(admin(), request).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asString();
    }

    private ResultActions putJob(String id, UpdateJobRequest request) throws Exception {
        return mockMvc.perform(put("/api/v1/jobs/" + id).cookie(admin())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request)));
    }

    private static UpdateJobRequest update(CreateJobRequest c, EmploymentType type, EngagementRequest engagement) {
        UpdateJobRequest u = new UpdateJobRequest();
        u.setTitle(c.getTitle());
        u.setDescription(c.getDescription());
        u.setEmploymentType(type);
        u.setWorkMode(c.getWorkMode());
        u.setNumberOfPositions(c.getNumberOfPositions());
        u.setClient(c.getClient());
        u.setMinSalary(c.getMinSalary());
        u.setMaxSalary(c.getMaxSalary());
        u.setCurrency(c.getCurrency());
        u.setRequiredSkills(c.getRequiredSkills());
        u.setPreferredSkills(c.getPreferredSkills());
        u.setEngagement(engagement);
        return u;
    }

    // ============================================================ OPTIONS

    @Test
    void newTenant_getsTheDefaultOptions_onFirstRead_activeOnlyByDefault() throws Exception {
        JsonNode grouped = data(options(admin(), "").andExpect(status().isOk()));
        assertEquals(Set.of("PRICING_MODEL", "PAYMENT_BASIS", "ENGAGEMENT_TYPE", "AVAILABILITY",
                        "CURRENCY", "NOTICE_PERIOD", "SHIFT_TIMING"), Set.copyOf(grouped.propertyNames()));
        List<String> pricing = grouped.get("PRICING_MODEL").valueStream().map(o -> o.get("code").asString()).toList();
        assertEquals(List.of("HOURLY", "FIXED_PRICE", "MILESTONE", "RETAINER"), pricing);
        JsonNode hourly = grouped.get("PRICING_MODEL").get(0);
        assertEquals("HOUR", hourly.get("attributes").get("budgetUnit").asString());
        assertEquals("HOURLY", hourly.get("attributes").get("rateCardBillingType").asString());
        assertTrue(hourly.get("systemDefault").asBoolean());

        // Idempotent: a second read provisions nothing more.
        options(admin(), "").andExpect(status().isOk());
        assertEquals(30, jdbcTemplate.queryForObject("select count(*) from job_options where tenant_id = ?",
                Integer.class, tenant));
        assertEquals(List.of("INR", "USD", "GBP", "EUR"),
                grouped.get("CURRENCY").valueStream().map(o -> o.get("code").asString()).toList());
        assertEquals("₹", grouped.get("CURRENCY").get(0).get("attributes").get("symbol").asString());
        // Notice-period defaults are configuration: 30 Days for experienced hires, Immediate for freshers.
        Map<String, JsonNode> notice = new LinkedHashMap<>();
        grouped.get("NOTICE_PERIOD").valueStream().forEach(o -> notice.put(o.get("code").asString(), o));
        assertTrue(notice.get("DAYS_30").get("attributes").get("defaultForExperienced").asBoolean());
        assertTrue(notice.get("IMMEDIATE").get("attributes").get("defaultForFreshers").asBoolean());
        assertEquals(1, notice.values().stream().filter(o -> o.get("attributes").has("defaultForExperienced")).count());
    }

    @Test
    void categories_describeTheirAttributeSchema() throws Exception {
        JsonNode categories = data(mockMvc.perform(get("/api/v1/jobs/option-categories").cookie(recruiter()))
                .andExpect(status().isOk()));
        assertEquals("PRICING_MODEL", categories.get(0).get("code").asString());
        assertEquals("enum", categories.get(0).get("attributeSchema").get("budgetUnit").get("type").asString());
        assertEquals("MULTIPLE", categories.get(3).get("selection").asString());
    }

    @Test
    void reads_areStaffOnly_writes_needATenantWideJobManager() throws Exception {
        options(recruiter(), "").andExpect(status().isOk());
        options(candidate(), "").andExpect(status().isForbidden());

        Map<String, Object> body = map("code", "DAILY_RATE", "label", "Daily",
                "attributes", map("budgetUnit", "DAY"));
        createOption(recruiter(), "PRICING_MODEL", body).andExpect(status().isForbidden());
        createOption(nonAdminJobManager(), "PRICING_MODEL", body).andExpect(status().isForbidden());
        createOption(candidate(), "PRICING_MODEL", body).andExpect(status().isForbidden());
        createOption(admin(), "PRICING_MODEL", body).andExpect(status().isCreated());
    }

    @Test
    void options_areTenantIsolated() throws Exception {
        String other = "t-" + UUID.randomUUID();
        createOption(admin(), "PRICING_MODEL", map("code", "DAILY_RATE", "label", "Daily",
                "attributes", map("budgetUnit", "DAY"))).andExpect(status().isCreated());

        JsonNode foreign = data(options(admin(other), "?categories=PRICING_MODEL"));
        assertFalse(foreign.get("PRICING_MODEL").valueStream().anyMatch(o -> o.get("code").asString().equals("DAILY_RATE")));

        // The other tenant cannot use (or even see) this tenant's option on a job.
        CreateJobRequest request = job(EmploymentType.FREELANCER,
                withPricing("DAILY_RATE", "TIMESHEET", null, List.of()));
        postJob(admin(other), request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unknown PRICING_MODEL option: DAILY_RATE"));
        mockMvc.perform(get("/api/v1/jobs/options/PRICING_MODEL/DAILY_RATE/usage").cookie(admin(other)))
                .andExpect(status().isNotFound());
    }

    @Test
    void create_validatesCodeUniquenessAndAttributesAgainstTheSchema() throws Exception {
        createOption(admin(), "PRICING_MODEL", map("code", "HOURLY", "label", "Again",
                "attributes", map("budgetUnit", "HOUR"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("JOB_OPTION_DUPLICATE_CODE"));
        createOption(admin(), "PRICING_MODEL", map("code", "daily", "label", "Daily",
                "attributes", map("budgetUnit", "DAY"))).andExpect(status().isBadRequest());
        createOption(admin(), "PRICING_MODEL", map("code", "DAILY_RATE", "label", "Daily",
                "attributes", map("budgetUnit", "FORTNIGHT"))).andExpect(status().isBadRequest());
        createOption(admin(), "PRICING_MODEL", map("code", "DAILY_RATE", "label", "Daily",
                "attributes", map("budgetUnit", "DAY", "colour", "red"))).andExpect(status().isBadRequest());
        createOption(admin(), "PRICING_MODEL", map("code", "DAILY_RATE", "label", "Daily"))
                .andExpect(status().isBadRequest()); // budgetUnit is required by the schema
        createOption(admin(), "PAYMENT_BASIS", map("code", "WEEKLY_PAY", "label", "Weekly",
                "attributes", map("allowedPricingModels", List.of("NO_SUCH_MODEL")))).andExpect(status().isBadRequest());
        createOption(admin(), "NO_SUCH_CATEGORY", map("code", "X1", "label", "X")).andExpect(status().isNotFound());
    }

    @Test
    void options_canNeverBeDeleted() throws Exception {
        options(admin(), "").andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/jobs/options/PRICING_MODEL/HOURLY").cookie(admin()))
                .andExpect(status().isMethodNotAllowed());
        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("delete from job_options where tenant_id = ?", tenant));
        assertTrue(ex.getMessage().contains("JOB_OPTION_DELETE_PROHIBITED"), ex.getMessage());
        DataAccessException renamed = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("update job_options set code = 'RENAMED' where tenant_id = ? and code = 'HOURLY'",
                        tenant));
        assertTrue(renamed.getMessage().contains("JOB_OPTION_IDENTITY_IMMUTABLE"), renamed.getMessage());
    }

    @Test
    void update_isOptimisticallyLocked() throws Exception {
        options(admin(), "").andExpect(status().isOk());
        int v = version("ENGAGEMENT_TYPE", "PROJECT_BASED");
        updateOption("ENGAGEMENT_TYPE", "PROJECT_BASED", map("label", "Project", "version", v))
                .andExpect(status().isOk());
        updateOption("ENGAGEMENT_TYPE", "PROJECT_BASED", map("label", "Stale", "version", v))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("JOB_OPTION_STALE_VERSION"));
    }

    @Test
    void relabelling_showsOnTheJob_butHistoryKeepsTheLabelAsSaved() throws Exception {
        String id = createJob(job(EmploymentType.FREELANCER, hourly()));
        updateOption("PRICING_MODEL", "HOURLY", map("label", "Per hour (T&M)", "version",
                version("PRICING_MODEL", "HOURLY"), "attributes",
                map("budgetUnit", "HOUR", "requiresHoursPerWeek", true, "requiresMilestones", false,
                        "rateCardBillingType", "HOURLY"))).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/jobs/" + id).cookie(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.engagement.pricingModel.code").value("HOURLY"))
                .andExpect(jsonPath("$.engagement.pricingModel.label").value("Per hour (T&M)"));
        mockMvc.perform(get("/api/v1/jobs/" + id + "/versions/1").cookie(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.engagement.pricingModel.label").value("Hourly"))
                .andExpect(jsonPath("$.engagement.budgetUnit.code").value("HOUR"));
    }

    @Test
    void budgetUnit_cannotChangeOnceAJobUsesTheOption_butCanBefore() throws Exception {
        options(admin(), "").andExpect(status().isOk());
        Map<String, Object> monthly = map("budgetUnit", "WEEK", "requiresHoursPerWeek", true);
        updateOption("PRICING_MODEL", "RETAINER", map("label", "Retainer", "version",
                version("PRICING_MODEL", "RETAINER"), "attributes", monthly)).andExpect(status().isOk());

        String id = createJob(job(EmploymentType.FREELANCER, hourly()));
        updateOption("PRICING_MODEL", "HOURLY", map("label", "Hourly", "version", version("PRICING_MODEL", "HOURLY"),
                "attributes", map("budgetUnit", "DAY", "requiresHoursPerWeek", true, "rateCardBillingType", "HOURLY")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("JOB_OPTION_UNSAFE_CHANGE"))
                .andExpect(jsonPath("$.details[0]").value("totalJobs=1"));
        assertEquals("HOUR", jdbcTemplate.queryForObject("select budget_unit from jobs where id = ?::uuid",
                String.class, id));
    }

    @Test
    void behaviouralChange_toAnOptionInUse_needsAcknowledgement_andLeavesSavedJobsAlone() throws Exception {
        String id = createJob(job(EmploymentType.FREELANCER, hourly()));
        Map<String, Object> noHours = map("budgetUnit", "HOUR", "requiresHoursPerWeek", false,
                "rateCardBillingType", "HOURLY");
        updateOption("PRICING_MODEL", "HOURLY", map("label", "Hourly", "version", version("PRICING_MODEL", "HOURLY"),
                "attributes", noHours)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("JOB_OPTION_IMPACT_ACKNOWLEDGEMENT_REQUIRED"));
        updateOption("PRICING_MODEL", "HOURLY", map("label", "Hourly", "version", version("PRICING_MODEL", "HOURLY"),
                "attributes", noHours, "acknowledgeImpact", true)).andExpect(status().isOk());

        assertEquals(20, jdbcTemplate.queryForObject("select expected_hours_per_week from jobs where id = ?::uuid",
                Integer.class, id), "a saved job is never modified by an option change");
        mockMvc.perform(get("/api/v1/jobs/options/PRICING_MODEL/HOURLY/usage").cookie(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalJobs").value(1))
                .andExpect(jsonPath("$.data.openJobs").value(1));
    }

    @Test
    void deactivation_keepsExistingJobsValid_butBlocksNewUse() throws Exception {
        CreateJobRequest original = job(EmploymentType.FREELANCER, hourly());
        String id = createJob(original);
        mockMvc.perform(post("/api/v1/jobs/options/PAYMENT_BASIS/TIMESHEET/deactivate").cookie(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.active").value(false));

        mockMvc.perform(get("/api/v1/jobs/" + id).cookie(admin()))
                .andExpect(jsonPath("$.engagement.paymentBasis.code").value("TIMESHEET"))
                .andExpect(jsonPath("$.engagement.paymentBasis.active").value(false));
        options(admin(), "?categories=PAYMENT_BASIS")
                .andExpect(jsonPath("$.data.PAYMENT_BASIS[*].code", not(hasItem("TIMESHEET"))));

        postJob(admin(), job(EmploymentType.FREELANCER, hourly())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("PAYMENT_BASIS option TIMESHEET is inactive"));
        // Editing the existing job without changing its (now inactive) basis still works.
        putJob(id, update(original, EmploymentType.FREELANCER, hourly())).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/jobs/options/PAYMENT_BASIS/TIMESHEET/activate").cookie(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.active").value(true));
    }

    @Test
    void theLastActiveOptionOfARequiredCategory_cannotBeDeactivated() throws Exception {
        options(admin(), "").andExpect(status().isOk());
        for (String code : List.of("HOURLY", "FIXED_PRICE", "MILESTONE")) {
            mockMvc.perform(post("/api/v1/jobs/options/PRICING_MODEL/" + code + "/deactivate").cookie(admin()))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/v1/jobs/options/PRICING_MODEL/RETAINER/deactivate").cookie(admin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("JOB_OPTION_LAST_ACTIVE"));
        // Optional categories may be emptied.
        for (String code : List.of("PROJECT_BASED", "ONGOING_SUPPORT", "STAFF_AUGMENTATION")) {
            mockMvc.perform(post("/api/v1/jobs/options/ENGAGEMENT_TYPE/" + code + "/deactivate").cookie(admin()))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void currencyOptions_areThreeLetterCodes_withAValidatedSymbol() throws Exception {
        options(admin(), "").andExpect(status().isOk());
        createOption(admin(), "CURRENCY", map("code", "DIRHAM", "label", "AED",
                "attributes", map("symbol", "AED"))).andExpect(status().isBadRequest());
        createOption(admin(), "CURRENCY", map("code", "AED", "label", "AED",
                "attributes", map("symbol", "  "))).andExpect(status().isBadRequest());
        createOption(admin(), "CURRENCY", map("code", "AED", "label", "AED",
                "attributes", map("symbol", "TOO-LONG-SYMBOL"))).andExpect(status().isBadRequest());
        createOption(admin(), "CURRENCY", map("code", "AED", "label", "UAE dirham",
                "attributes", map("symbol", "د.إ"))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.attributes.symbol").value("د.إ"));
    }

    // ============================================================ REFERENCE

    @Test
    void reference_servesTheCodeDefinedWorkflowTypes_publicly_andCannotBeEdited() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/reference")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.employmentTypes[*].code").value(org.hamcrest.Matchers.contains(
                        "FULL_TIME", "PART_TIME", "CONTRACT", "CONSULTANT", "INTERNSHIP", "TEMPORARY", "FREELANCER")))
                .andExpect(jsonPath("$.data.employmentTypes[0].label").value("Full-time"))
                .andExpect(jsonPath("$.data.employmentTypes[2].fixedTerm").value(true))
                .andExpect(jsonPath("$.data.employmentTypes[2].payPeriod").value("MONTH"))
                .andExpect(jsonPath("$.data.employmentTypes[6].payPeriod").value("PRICING_MODEL"))
                .andExpect(jsonPath("$.data.employmentTypes[6].commercialTrack").value("RATE_CARD"))
                .andExpect(jsonPath("$.data.workModes[*].code").value(org.hamcrest.Matchers.contains(
                        "ONSITE", "REMOTE", "HYBRID")))
                .andExpect(jsonPath("$.data.workModes[0].label").value("WFO"))
                .andExpect(jsonPath("$.data.workModes[1].locationRequired").value(false));
        // Not an option category: there is nothing to create, edit or deactivate.
        createOption(admin(), "EMPLOYMENT_TYPE", map("code", "GIG", "label", "Gig")).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/jobs/reference").cookie(admin())).andExpect(status().isMethodNotAllowed());
    }

    // ========================================================= ENGAGEMENT

    @Test
    void freelancerJob_savesAndReturnsTheCompleteEngagement() throws Exception {
        List<EngagementRequest.Milestone> milestones = List.of(
                new EngagementRequest.Milestone("Pilot batch", LocalDate.of(2026, 12, 20), null,
                        new BigDecimal("40"), "On QA sign-off"),
                new EngagementRequest.Milestone("Full dataset", LocalDate.of(2027, 2, 28), null,
                        new BigDecimal("60"), null));
        EngagementRequest engagement = new EngagementRequest("MILESTONE", "ON_MILESTONE", "PROJECT_BASED",
                List.of("PART_TIME_AVAILABILITY", "WEEKENDS"), null, "Overview", "Scope",
                List.of("Pilot labels", "Full labels"), List.of("98% agreement", "No PHI"), milestones,
                LocalDate.of(2026, 12, 1), LocalDate.of(2027, 3, 31), false, "2h overlap", "Weekends ok");
        String id = createJob(job(EmploymentType.FREELANCER, engagement));

        mockMvc.perform(get("/api/v1/jobs/" + id).cookie(recruiter())).andExpect(status().isOk())
                .andExpect(jsonPath("$.engagement.pricingModel.code").value("MILESTONE"))
                .andExpect(jsonPath("$.engagement.paymentBasis.code").value("ON_MILESTONE"))
                .andExpect(jsonPath("$.engagement.budgetUnit.code").value("PROJECT"))
                .andExpect(jsonPath("$.engagement.budgetUnit.label").value("for the whole project"))
                .andExpect(jsonPath("$.engagement.availability[*].code").value(
                        org.hamcrest.Matchers.contains("PART_TIME_AVAILABILITY", "WEEKENDS")))
                .andExpect(jsonPath("$.engagement.deliverables[1]").value("Full labels"))
                .andExpect(jsonPath("$.engagement.acceptanceCriteria[0]").value("98% agreement"))
                .andExpect(jsonPath("$.engagement.milestones[0].percentage").value(40.0))
                .andExpect(jsonPath("$.engagement.milestones[0].paymentConditions").value("On QA sign-off"))
                .andExpect(jsonPath("$.engagement.expectedEndDate").value("2027-03-31"))
                .andExpect(jsonPath("$.engagement.engagementOngoing").value(false))
                .andExpect(jsonPath("$.minSalary").value(500))
                .andExpect(jsonPath("$.preferredSkills[0]").value("Python"));
    }

    @Test
    void engagementRules_areDrivenByTheConfiguredOptions() throws Exception {
        record Case(String why, EngagementRequest engagement, String message) {
        }
        List<Case> cases = List.of(
                new Case("payment basis not allowed with the pricing model",
                        withPricing("FIXED_PRICE", "TIMESHEET", null, List.of()),
                        "Payment basis TIMESHEET is not available with pricing model FIXED_PRICE."),
                new Case("HOURLY requires hours per week",
                        withPricing("HOURLY", "TIMESHEET", null, List.of()),
                        "expectedHoursPerWeek is required for pricing model HOURLY."),
                new Case("MILESTONE requires milestones",
                        withPricing("MILESTONE", "ON_MILESTONE", null, List.of()),
                        "At least one milestone is required for pricing model MILESTONE."),
                new Case("percentages must total 100",
                        withPricing("MILESTONE", "ON_MILESTONE", null, List.of(new EngagementRequest.Milestone(
                                "Half", null, null, new BigDecimal("50"), null))),
                        "Milestone percentages must add up to 100 (they add up to 50)."),
                new Case("no mixing amounts and percentages",
                        withPricing("MILESTONE", "ON_MILESTONE", null, List.of(
                                new EngagementRequest.Milestone("A", null, new BigDecimal("100"), null, null),
                                new EngagementRequest.Milestone("B", null, null, new BigDecimal("100"), null))),
                        "Use amounts for every milestone or percentages for every milestone, not a mix."),
                new Case("milestone amounts within the project budget",
                        withPricing("FIXED_PRICE", "ON_COMPLETION", null, List.of(
                                new EngagementRequest.Milestone("All", null, new BigDecimal("1000"), null, null))),
                        "Milestone amounts add up to 1000, more than the maximum budget 900."),
                new Case("pricing model required",
                        withPricing(null, "TIMESHEET", 10, List.of()),
                        "pricingModel is required for a FREELANCER job."),
                new Case("end date and ongoing are exclusive",
                        new EngagementRequest("FIXED_PRICE", "ON_COMPLETION", null, List.of(), null, "O", null,
                                List.of("D"), List.of(), List.of(), LocalDate.of(2026, 12, 1),
                                LocalDate.of(2027, 1, 1), true, null, null),
                        "Give either expectedEndDate or engagementOngoing=true for a FREELANCER job, not both or neither."),
                new Case("end not before start",
                        new EngagementRequest("FIXED_PRICE", "ON_COMPLETION", null, List.of(), null, "O", null,
                                List.of("D"), List.of(), List.of(), LocalDate.of(2026, 12, 1),
                                LocalDate.of(2026, 11, 1), false, null, null),
                        "expectedEndDate cannot be earlier than expectedStartDate."),
                new Case("a deliverable is required",
                        new EngagementRequest("FIXED_PRICE", "ON_COMPLETION", null, List.of(), null, "O", null,
                                List.of(), List.of(), List.of(), LocalDate.of(2026, 12, 1), null, true, null, null),
                        "At least one deliverable is required for a FREELANCER job."),
                new Case("unknown availability option",
                        new EngagementRequest("FIXED_PRICE", "ON_COMPLETION", null, List.of("NIGHTS"), null, "O",
                                null, List.of("D"), List.of(), List.of(), LocalDate.of(2026, 12, 1), null, true,
                                null, null),
                        "Unknown AVAILABILITY option: NIGHTS"));
        for (Case c : cases) {
            postJob(admin(), job(EmploymentType.FREELANCER, c.engagement()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(c.message()));
        }
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from jobs where tenant_id = ?",
                Integer.class, tenant), "every invalid request was rejected before anything was stored");
    }

    @Test
    void milestones_followTheConfiguredRule_hiddenForHourlyAndRetainer_optionalForFixedPrice() throws Exception {
        EngagementRequest.Milestone half = new EngagementRequest.Milestone("Half", null, null, new BigDecimal("50"), null);
        List<EngagementRequest.Milestone> twoHalves = List.of(half, half);

        postJob(admin(), job(EmploymentType.FREELANCER, withPricing("HOURLY", "TIMESHEET", 20, twoHalves)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "Pricing model HOURLY does not use milestones; remove them or choose a model that does."));
        postJob(admin(), job(EmploymentType.FREELANCER, withPricing("RETAINER", "MONTHLY_INVOICE", 20, twoHalves)))
                .andExpect(status().isBadRequest());
        postJob(admin(), job(EmploymentType.FREELANCER, withPricing("FIXED_PRICE", "ON_COMPLETION", null, List.of())))
                .andExpect(status().isCreated());
        postJob(admin(), job(EmploymentType.FREELANCER, withPricing("FIXED_PRICE", "ON_COMPLETION", null, twoHalves)))
                .andExpect(status().isCreated());
        postJob(admin(), job(EmploymentType.FREELANCER, withPricing("MILESTONE", "ON_MILESTONE", null, List.of())))
                .andExpect(status().isBadRequest());

        // The rule is data: an admin allowing milestones on HOURLY makes them valid there.
        updateOption("PRICING_MODEL", "HOURLY", map("label", "Hourly", "version", version("PRICING_MODEL", "HOURLY"),
                "attributes", map("budgetUnit", "HOUR", "requiresHoursPerWeek", true, "allowsMilestones", true,
                        "rateCardBillingType", "HOURLY"))).andExpect(status().isOk());
        postJob(admin(), job(EmploymentType.FREELANCER, withPricing("HOURLY", "TIMESHEET", 20, twoHalves)))
                .andExpect(status().isCreated());
    }

    @Test
    void createEditReload_keepsTheEngagementAndItsHistory() throws Exception {
        CreateJobRequest original = job(EmploymentType.FREELANCER, hourly());
        String id = createJob(original);
        EngagementRequest changed = new EngagementRequest("FIXED_PRICE", "ON_COMPLETION", "ONGOING_SUPPORT",
                List.of("WEEKENDS"), null, "New overview", "New scope", List.of("Report"), List.of(),
                List.of(new EngagementRequest.Milestone("All", null, new BigDecimal("800"), null, "Net 30")),
                LocalDate.of(2027, 1, 4), LocalDate.of(2027, 2, 26), false, null, null);
        putJob(id, update(original, EmploymentType.FREELANCER, changed)).andExpect(status().isOk());

        // Reload: the saved engagement comes back as edited.
        mockMvc.perform(get("/api/v1/jobs/" + id).cookie(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.engagement.pricingModel.code").value("FIXED_PRICE"))
                .andExpect(jsonPath("$.engagement.budgetUnit.code").value("PROJECT"))
                .andExpect(jsonPath("$.engagement.expectedHoursPerWeek").doesNotExist())
                .andExpect(jsonPath("$.engagement.milestones[0].amount").value(800))
                .andExpect(jsonPath("$.engagement.availability[0].code").value("WEEKENDS"));
        // History: version 1 still holds the original engagement, version 2 the edit.
        mockMvc.perform(get("/api/v1/jobs/" + id + "/versions/1").cookie(admin()))
                .andExpect(jsonPath("$.engagement.pricingModel.code").value("HOURLY"))
                .andExpect(jsonPath("$.engagement.expectedHoursPerWeek").value(20));
        mockMvc.perform(get("/api/v1/jobs/" + id + "/versions/2").cookie(admin()))
                .andExpect(jsonPath("$.engagement.pricingModel.code").value("FIXED_PRICE"))
                .andExpect(jsonPath("$.engagement.milestones[0].paymentConditions").value("Net 30"));
    }

    @Test
    void engagement_isRequiredForFreelancer_andRefusedForEveryOtherType() throws Exception {
        postJob(admin(), job(EmploymentType.FREELANCER, null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("engagement details are required for a FREELANCER job."));
        for (EmploymentType type : EmploymentType.values()) {
            if (type == EmploymentType.FREELANCER) {
                continue;
            }
            postJob(admin(), job(type, hourly())).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(
                            "engagement details apply only to FREELANCER jobs; this job is " + type + "."));
            createJob(job(type, null)); // the existing workflow is unchanged
        }
        assertEquals(6, jdbcTemplate.queryForObject("select count(*) from jobs where tenant_id = ?"
                + " and pricing_model_option_id is null and budget_unit is null", Integer.class, tenant));
    }

    @Test
    void changingAFreelancerJobToAnotherType_removesItsEngagement() throws Exception {
        CreateJobRequest original = job(EmploymentType.FREELANCER, hourly());
        String id = createJob(original);
        assertEquals(1, jdbcTemplate.queryForObject("select count(*) from job_availability_selections"
                + " where job_id = ?::uuid", Integer.class, id));

        putJob(id, update(original, EmploymentType.CONTRACT, null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.engagement").doesNotExist());
        assertEquals(0, jdbcTemplate.queryForObject("select (select count(*) from job_availability_selections"
                + " where job_id = ?::uuid) + (select count(*) from job_engagement_items where job_id = ?::uuid)"
                + " + (select count(*) from jobs where id = ?::uuid and pricing_model_option_id is not null)",
                Integer.class, id, id, id));
    }

    @Test
    void database_refusesEngagementOnNonFreelancerJobs_evenBypassingTheService() throws Exception {
        String id = createJob(job(EmploymentType.FULL_TIME, null));
        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("update jobs set project_overview = 'x' where id = ?::uuid", id));
        assertTrue(ex.getMessage().contains("ck_jobs_engagement_freelancer_only"), ex.getMessage());
        DataAccessException child = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into job_engagement_items (job_id, item_type, sequence_no, text)"
                        + " values (?::uuid, 'DELIVERABLE', 1, 'x')", id));
        assertTrue(child.getMessage().contains("JOB_ENGAGEMENT_FREELANCER_ONLY"), child.getMessage());
    }

    @Test
    void database_refusesAnOptionFromAnotherTenantOrCategory() throws Exception {
        String id = createJob(job(EmploymentType.FREELANCER, hourly()));
        String other = "t-" + UUID.randomUUID();
        options(admin(other), "").andExpect(status().isOk());
        UUID foreignHourly = jdbcTemplate.queryForObject("select id from job_options where tenant_id = ?"
                + " and code = 'HOURLY'", UUID.class, other);
        UUID ownTimesheet = jdbcTemplate.queryForObject("select id from job_options where tenant_id = ?"
                + " and code = 'TIMESHEET'", UUID.class, tenant);

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "update jobs set pricing_model_option_id = ? where id = ?::uuid", foreignHourly, id));
        DataAccessException wrongCategory = assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "update jobs set pricing_model_option_id = ? where id = ?::uuid", ownTimesheet, id));
        assertTrue(wrongCategory.getMessage().contains("JOB_OPTION_CATEGORY_MISMATCH"), wrongCategory.getMessage());
    }

    @Test
    void candidateView_showsScopeAndTimeline_butNoCommercialTerms() throws Exception {
        List<EngagementRequest.Milestone> milestones = List.of(new EngagementRequest.Milestone("All", null,
                new BigDecimal("800"), null, "Net 30"));
        EngagementRequest engagement = new EngagementRequest("FIXED_PRICE", "ON_COMPLETION", "PROJECT_BASED",
                List.of(), null, "Overview", "Scope", List.of("Labels"), List.of("Accuracy"), milestones,
                LocalDate.of(2026, 12, 1), null, true, "IST", null);
        String id = createJob(job(EmploymentType.FREELANCER, engagement));

        CandidateJobView view = jobService.getCandidateJobView(UUID.fromString(id), tenant);
        JsonNode node = json.readTree(json.writeValueAsString(view));
        JsonNode e = node.get("engagement");
        assertEquals("Fixed price", e.get("pricingModel").get("label").asString());
        assertEquals("Scope", e.get("projectScope").asString());
        assertEquals("Labels", e.get("deliverables").get(0).asString());
        assertEquals("All", e.get("milestones").get(0).get("description").asString());
        String serialised = node.toString();
        for (String hidden : List.of("paymentBasis", "budgetUnit", "amount", "percentage", "paymentConditions",
                "attributes", "minSalary", "maxSalary", "ON_COMPLETION", "Net 30", "800")) {
            assertFalse(serialised.contains(hidden), hidden + " leaked into the candidate view: " + serialised);
        }

        String fullTime = createJob(job(EmploymentType.FULL_TIME, null));
        assertNull(jobService.getCandidateJobView(UUID.fromString(fullTime), tenant).engagement());
    }

    // ---------------------------------------------- notice-period defaults (V20, exclusive attributes)

    private String noticeDefault(Cookie who, String key) throws Exception {
        List<String> holders = data(options(who, "?includeInactive=true&categories=NOTICE_PERIOD"))
                .get("NOTICE_PERIOD").valueStream()
                .filter(o -> o.get("attributes").path(key).asBoolean(false))
                .map(o -> o.get("code").asString()).toList();
        assertTrue(holders.size() <= 1, key + " is set on " + holders);
        return holders.isEmpty() ? null : holders.get(0);
    }

    private ResultActions setNoticeAttributes(String code, String label, Map<String, Object> attributes)
            throws Exception {
        return updateOption("NOTICE_PERIOD", code, map("label", label, "version", version("NOTICE_PERIOD", code),
                "attributes", attributes));
    }

    @Test
    void noticeDefaults_aSecondDefaultIsRefused_onUpdateAndOnCreate() throws Exception {
        assertEquals("DAYS_30", noticeDefault(admin(), "defaultForExperienced"));
        assertEquals("IMMEDIATE", noticeDefault(admin(), "defaultForFreshers"));

        setNoticeAttributes("DAYS_45", "45 Days", map("defaultForExperienced", true))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("JOB_OPTION_EXCLUSIVE_ATTRIBUTE_TAKEN"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("DAYS_30 already is")))
                .andExpect(jsonPath("$.details[0]").value("attribute=defaultForExperienced"))
                .andExpect(jsonPath("$.details[1]").value("heldBy=DAYS_30"));
        setNoticeAttributes("DAYS_15", "15 Days", map("defaultForFreshers", true))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.details[1]").value("heldBy=IMMEDIATE"));
        createOption(admin(), "NOTICE_PERIOD", map("code", "DAYS_120", "label", "120 Days", "sortOrder", 7,
                "attributes", map("defaultForExperienced", true)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("JOB_OPTION_EXCLUSIVE_ATTRIBUTE_TAKEN"));

        // Nothing changed: no new option, the defaults are where they were, versions untouched.
        assertFalse(data(options(admin(), "?includeInactive=true&categories=NOTICE_PERIOD")).get("NOTICE_PERIOD")
                .valueStream().anyMatch(o -> o.get("code").asString().equals("DAYS_120")));
        assertEquals("DAYS_30", noticeDefault(admin(), "defaultForExperienced"));
        assertEquals("IMMEDIATE", noticeDefault(admin(), "defaultForFreshers"));
        assertEquals(0, version("NOTICE_PERIOD", "DAYS_45"));

        // Re-saving the option that already holds the default, or saving others with false, is fine.
        setNoticeAttributes("DAYS_30", "30 Days", map("defaultForExperienced", true)).andExpect(status().isOk());
        setNoticeAttributes("DAYS_45", "45 Days", map("defaultForExperienced", false)).andExpect(status().isOk());
    }

    @Test
    void noticeDefaults_canBeMoved_clearThenSet_andIdentifiersAreKept() throws Exception {
        options(admin(), "").andExpect(status().isOk());
        String idsSql = "select code || '=' || id from job_options where tenant_id = ?"
                + " and category_code = 'NOTICE_PERIOD' order by code";
        List<String> idsBefore = jdbcTemplate.queryForList(idsSql, String.class, tenant);

        setNoticeAttributes("DAYS_30", "30 Days", map()).andExpect(status().isOk());
        setNoticeAttributes("DAYS_45", "45 Days", map("defaultForExperienced", true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attributes.defaultForExperienced").value(true));
        setNoticeAttributes("IMMEDIATE", "Immediate", map()).andExpect(status().isOk());
        createOption(admin(), "NOTICE_PERIOD", map("code", "DAYS_7", "label", "7 Days", "sortOrder", 2,
                "attributes", map("defaultForFreshers", true))).andExpect(status().isCreated());

        assertEquals("DAYS_45", noticeDefault(admin(), "defaultForExperienced"));
        assertEquals("DAYS_7", noticeDefault(admin(), "defaultForFreshers"));
        // Same rows, same ids; the one new option is added alongside.
        List<String> idsAfter = jdbcTemplate.queryForList(idsSql, String.class, tenant);
        assertTrue(idsAfter.containsAll(idsBefore), idsBefore + " -> " + idsAfter);
        assertEquals(idsBefore.size() + 1, idsAfter.size());
    }

    @Test
    void noticeDefaults_anInactiveHolderStillCounts_soReactivationNeverMakesTwo() throws Exception {
        options(admin(), "").andExpect(status().isOk()); // provisions the tenant's defaults
        mockMvc.perform(post("/api/v1/jobs/options/NOTICE_PERIOD/DAYS_30/deactivate").cookie(admin()))
                .andExpect(status().isOk());
        setNoticeAttributes("DAYS_45", "45 Days", map("defaultForExperienced", true))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("DAYS_30 (inactive)")));
    }

    @Test
    void noticeDefaults_areCheckedPerTenant_only() throws Exception {
        String other = "t-" + UUID.randomUUID();
        // The other tenant moves its default; this tenant is not consulted and not changed.
        updateOptionAs(admin(other), "NOTICE_PERIOD", "DAYS_30", map("label", "30 Days", "version",
                versionAs(admin(other), "NOTICE_PERIOD", "DAYS_30"), "attributes", map())).andExpect(status().isOk());
        updateOptionAs(admin(other), "NOTICE_PERIOD", "DAYS_60", map("label", "60 Days", "version",
                versionAs(admin(other), "NOTICE_PERIOD", "DAYS_60"), "attributes",
                map("defaultForExperienced", true))).andExpect(status().isOk());

        assertEquals("DAYS_60", noticeDefault(admin(other), "defaultForExperienced"));
        assertEquals("DAYS_30", noticeDefault(admin(), "defaultForExperienced"));
        setNoticeAttributes("DAYS_60", "60 Days", map("defaultForExperienced", true))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.details[1]").value("heldBy=DAYS_30"));
    }

    private ResultActions updateOptionAs(Cookie who, String category, String code, Map<String, Object> body)
            throws Exception {
        return mockMvc.perform(put("/api/v1/jobs/options/" + category + "/" + code).cookie(who)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private int versionAs(Cookie who, String category, String code) throws Exception {
        for (JsonNode o : data(options(who, "?includeInactive=true&categories=" + category)).get(category)) {
            if (o.get("code").asString().equals(code)) {
                return o.get("version").asInt();
            }
        }
        throw new AssertionError("no option " + code);
    }

    @Test
    void preferredSkills_surviveAnUpdateThatSendsThem() throws Exception {
        CreateJobRequest original = job(EmploymentType.FULL_TIME, null);
        String id = createJob(original);
        putJob(id, update(original, EmploymentType.FULL_TIME, null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.preferredSkills[0]").value("Python"));
    }
}
