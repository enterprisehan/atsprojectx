package com.handigital.talenthiring.applicationservice.client;

import com.handigital.talenthiring.applicationservice.dto.CandidatePortalApplicationResponse;
import com.handigital.talenthiring.applicationservice.entity.Application;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Job Service V19: the candidate-safe freelancer engagement in job-service's
 * candidate view reaches the candidate portal unchanged, and its absence (every
 * other job type) stays absent.
 */
class CandidateJobViewEngagementTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void candidateView_engagementIsParsedAndRelayedToThePortal() throws Exception {
        String body = """
                {"id":"6c2f1d0e-0000-4000-8000-000000000001","title":"Data Annotator",
                 "employmentType":"FREELANCER","requiredSkills":["Labelling"],
                 "engagement":{"pricingModel":{"code":"FIXED_PRICE","label":"Fixed price"},
                               "projectScope":"10k images","deliverables":["Labels"],
                               "milestones":[{"sequence":1,"description":"All","targetDate":null}],
                               "expectedStartDate":"2026-12-01","engagementOngoing":true}}""";
        JobSummary job = json.readValue(body, JobSummary.class);

        @SuppressWarnings("unchecked")
        Map<String, Object> pricing = (Map<String, Object>) job.engagement().get("pricingModel");
        assertEquals("Fixed price", pricing.get("label"));
        assertEquals(List.of("Labels"), job.engagement().get("deliverables"));

        CandidatePortalApplicationResponse response = CandidatePortalApplicationResponse.from(
                new Application(), null, null, null, null, "Labelling", "JD", job.engagement());
        assertEquals("10k images", response.engagement().get("projectScope"));
    }

    /**
     * Even if Job Service ever sent commercial or configuration fields, the
     * portal response keeps only the candidate-safe ones (allow-list).
     */
    @Test
    void portalResponse_dropsAnythingNotCandidateSafe_evenIfJobServiceSentIt() throws Exception {
        String leaky = """
                {"title":"Data Annotator","employmentType":"FREELANCER",
                 "engagement":{
                   "pricingModel":{"code":"MILESTONE","label":"Milestone-based","active":true,
                                   "attributes":{"budgetUnit":"PROJECT","requiresMilestones":true}},
                   "paymentBasis":{"code":"ON_MILESTONE","label":"On milestone completion"},
                   "engagementType":{"code":"PROJECT_BASED","label":"Project-based","attributes":{}},
                   "availability":[{"code":"WEEKENDS","label":"Weekends","active":true}],
                   "budgetUnit":{"code":"PROJECT","label":"per project"},
                   "minBudget":151234,"maxBudget":276543,"currency":"GBP",
                   "projectOverview":"Label a retail image set","projectScope":"40k product images",
                   "deliverables":["Labelled dataset"],"acceptanceCriteria":["98% agreement"],
                   "milestones":[{"sequence":1,"description":"Pilot batch","targetDate":"2026-12-15",
                                  "amount":"98765.43","percentage":"37.50","paymentConditions":"Net 45"}],
                   "expectedStartDate":"2026-12-01","expectedEndDate":"2027-03-31","engagementOngoing":false,
                   "timezoneOverlap":"4h overlap with IST","availabilityNotes":"Weekdays only",
                   "internalNotes":"client pays 20% margin"}}""";
        JobSummary job = json.readValue(leaky, JobSummary.class);
        CandidatePortalApplicationResponse response = CandidatePortalApplicationResponse.from(
                new Application(), null, null, null, null, "Labelling", "JD", job.engagement());

        String relayed = json.writeValueAsString(response.engagement());
        for (String hidden : List.of("paymentBasis", "ON_MILESTONE", "budgetUnit", "minBudget", "maxBudget",
                "151234", "276543", "GBP", "amount", "98765.43", "percentage", "37.5", "paymentConditions",
                "Net 45", "attributes", "requiresMilestones", "\"active\"", "internalNotes", "20% margin")) {
            assertFalse(relayed.contains(hidden), hidden + " reached the candidate portal: " + relayed);
        }

        Map<String, Object> e = response.engagement();
        assertEquals(Map.of("code", "MILESTONE", "label", "Milestone-based"), e.get("pricingModel"));
        assertEquals(Map.of("code", "PROJECT_BASED", "label", "Project-based"), e.get("engagementType"));
        assertEquals(List.of(Map.of("code", "WEEKENDS", "label", "Weekends")), e.get("availability"));
        assertEquals(List.of(Map.of("sequence", 1, "description", "Pilot batch", "targetDate", "2026-12-15")),
                e.get("milestones"));
        assertEquals("Label a retail image set", e.get("projectOverview"));
        assertEquals("40k product images", e.get("projectScope"));
        assertEquals(List.of("Labelled dataset"), e.get("deliverables"));
        assertEquals(List.of("98% agreement"), e.get("acceptanceCriteria"));
        assertEquals("2026-12-01", e.get("expectedStartDate"));
        assertEquals("2027-03-31", e.get("expectedEndDate"));
        assertEquals(false, e.get("engagementOngoing"));
        assertEquals("4h overlap with IST", e.get("timezoneOverlap"));
        assertEquals("Weekdays only", e.get("availabilityNotes"));
    }

    @Test
    void nonFreelancerJob_hasNoEngagement() throws Exception {
        JobSummary job = json.readValue("{\"title\":\"Engineer\",\"employmentType\":\"FULL_TIME\"}", JobSummary.class);
        assertNull(job.engagement());
        assertNull(CandidatePortalApplicationResponse.from(new Application()).engagement());
    }
}
