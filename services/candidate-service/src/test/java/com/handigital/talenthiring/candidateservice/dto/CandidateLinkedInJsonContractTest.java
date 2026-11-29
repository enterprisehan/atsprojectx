package com.handigital.talenthiring.candidateservice.dto;

import com.handigital.talenthiring.candidateservice.dto.request.CandidateCreateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateUpdateRequest;
import com.handigital.talenthiring.candidateservice.dto.response.CandidateResponse;
import com.handigital.talenthiring.candidateservice.dto.response.CandidateSummaryResponse;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Locks in the external JSON contract for the LinkedIn field: the wire name is
 * "linkedin" (matching the Python/frontend contract), even though the
 * internal Java field/DB column remain "linkedinUrl".
 */
class CandidateLinkedInJsonContractTest {

    private static final String LINKEDIN_URL = "https://linkedin.com/in/example";

    private final JsonMapper objectMapper = new JsonMapper();

    @Test
    void createRequest_deserializes_linkedin_intoLinkedinUrlField() {
        String json = "{\"linkedin\":\"" + LINKEDIN_URL + "\"}";

        CandidateCreateRequest request =
                objectMapper.readValue(json, CandidateCreateRequest.class);

        assertEquals(LINKEDIN_URL, request.getLinkedinUrl());
    }

    @Test
    void createRequest_serializes_asLinkedin_notLinkedinUrl() {
        CandidateCreateRequest request = new CandidateCreateRequest();
        request.setLinkedinUrl(LINKEDIN_URL);

        String json = objectMapper.writeValueAsString(request);

        assertTrue(json.contains("\"linkedin\":\"" + LINKEDIN_URL + "\""));
        assertFalse(json.contains("linkedinUrl"));
    }

    @Test
    void updateRequest_deserializes_linkedin_intoLinkedinUrlField() {
        String json = "{\"linkedin\":\"" + LINKEDIN_URL + "\"}";

        CandidateUpdateRequest request =
                objectMapper.readValue(json, CandidateUpdateRequest.class);

        assertEquals(LINKEDIN_URL, request.getLinkedinUrl());
    }

    @Test
    void updateRequest_serializes_asLinkedin_notLinkedinUrl() {
        CandidateUpdateRequest request = new CandidateUpdateRequest();
        request.setLinkedinUrl(LINKEDIN_URL);

        String json = objectMapper.writeValueAsString(request);

        assertTrue(json.contains("\"linkedin\":\"" + LINKEDIN_URL + "\""));
        assertFalse(json.contains("linkedinUrl"));
    }

    @Test
    void response_serializes_asLinkedin_notLinkedinUrl() {
        Candidate candidate = new Candidate();
        candidate.setLinkedinUrl(LINKEDIN_URL);

        CandidateResponse response = CandidateResponse.from(candidate);

        String json = objectMapper.writeValueAsString(response);

        assertTrue(json.contains("\"linkedin\":\"" + LINKEDIN_URL + "\""));
        assertFalse(json.contains("linkedinUrl"));
    }

    @Test
    void summaryResponse_hasNoLinkedInField_soNothingToRename() {
        CandidateSummaryResponse response = new CandidateSummaryResponse();

        String json = objectMapper.writeValueAsString(response);

        assertFalse(json.toLowerCase().contains("linkedin"));
    }
}
