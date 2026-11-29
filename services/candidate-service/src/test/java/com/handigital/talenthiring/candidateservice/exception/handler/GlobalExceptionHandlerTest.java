package com.handigital.talenthiring.candidateservice.exception.handler;

import com.handigital.talenthiring.candidateservice.dto.ApiErrorResponse;
import com.handigital.talenthiring.candidateservice.exception.CandidateNotFoundException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
        request = new MockHttpServletRequest();
        request.setRequestURI("/api/v1/candidates/123");
        request.setMethod("GET");
    }

    @Test
    void handleCandidateNotFound_returns404WithCorrectResponse() {
        CandidateNotFoundException ex = new CandidateNotFoundException("Candidate not found: 123");

        ResponseEntity<ApiErrorResponse> response = handler.handleCandidateNotFound(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(404);
        assertThat(response.getBody().getError()).isEqualTo("CANDIDATE_NOT_FOUND");
        assertThat(response.getBody().getMessage()).isEqualTo("Candidate not found: 123");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
        assertThat(response.getBody().getTimestamp()).isNotNull();
        assertThat(response.getBody().getDetails()).isEmpty();
    }

    @Test
    void handleIllegalArgument_returns400WithCorrectResponse() {
        IllegalArgumentException ex = new IllegalArgumentException("Action is required");

        ResponseEntity<ApiErrorResponse> response = handler.handleIllegalArgument(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(400);
        assertThat(response.getBody().getError()).isEqualTo("INVALID_REQUEST_PARAMETER");
        assertThat(response.getBody().getMessage()).isEqualTo("Action is required");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
        assertThat(response.getBody().getTimestamp()).isNotNull();
        assertThat(response.getBody().getDetails()).isEmpty();
    }

    @Test
    void handleIllegalState_returns400WithCorrectResponse() {
        IllegalStateException ex = new IllegalStateException("Invalid candidate state");

        ResponseEntity<ApiErrorResponse> response = handler.handleIllegalState(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(400);
        assertThat(response.getBody().getError()).isEqualTo("INVALID_STATE");
        assertThat(response.getBody().getMessage()).isEqualTo("Invalid candidate state");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
        assertThat(response.getBody().getDetails()).isEmpty();
    }

    @Test
    void handleAccessDenied_returns403WithCorrectResponse() {
        AccessDeniedException ex = new AccessDeniedException("Tenant mismatch");

        ResponseEntity<ApiErrorResponse> response = handler.handleAccessDenied(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(403);
        assertThat(response.getBody().getError()).isEqualTo("PERMISSION_DENIED");
        assertThat(response.getBody().getMessage()).isEqualTo("Tenant mismatch");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
        assertThat(response.getBody().getDetails()).isEmpty();
    }

    @Test
    void handleMissingHeader_returns400WithCorrectResponse() throws Exception {
        Method method = this.getClass().getDeclaredMethod("setUp");
        MethodParameter parameter = new MethodParameter(method, -1);
        MissingRequestHeaderException ex = new MissingRequestHeaderException("X-Tenant-ID", parameter);

        ResponseEntity<ApiErrorResponse> response = handler.handleMissingHeader(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(400);
        assertThat(response.getBody().getError()).isEqualTo("MISSING_REQUIRED_HEADER");
        assertThat(response.getBody().getMessage()).isEqualTo("Missing required header: X-Tenant-ID");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
    }

    @Test
    void handleValidation_returns400WithValidationDetails() {
        BindingResult bindingResult = mock(BindingResult.class);
        FieldError fieldError1 = new FieldError("candidateCreateRequest", "name", "name is required");
        FieldError fieldError2 = new FieldError("candidateCreateRequest", "email", "email is required");
        when(bindingResult.getFieldErrors()).thenReturn(List.of(fieldError1, fieldError2));

        MethodArgumentNotValidException ex = new MethodArgumentNotValidException(null, bindingResult);

        ResponseEntity<ApiErrorResponse> response = handler.handleValidation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(400);
        assertThat(response.getBody().getError()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.getBody().getMessage()).isEqualTo("Validation failed");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
        assertThat(response.getBody().getDetails()).containsExactly("name is required", "email is required");
    }

    @Test
    void handleConstraintViolation_returns400WithConstraintDetails() {
        @SuppressWarnings("unchecked")
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        when(violation.getMessage()).thenReturn("must not be blank");

        ConstraintViolationException ex = new ConstraintViolationException(Set.of(violation));

        ResponseEntity<ApiErrorResponse> response = handler.handleConstraintViolation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(400);
        assertThat(response.getBody().getError()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.getBody().getMessage()).isEqualTo("Validation failed");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
        assertThat(response.getBody().getDetails()).containsExactly("must not be blank");
    }

    @Test
    void handleTypeMismatch_returns400WithParameterInfo() {
        MethodArgumentTypeMismatchException ex = new MethodArgumentTypeMismatchException(
                "abc", Integer.class, "candidateId", null, null);

        ResponseEntity<ApiErrorResponse> response = handler.handleTypeMismatch(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(400);
        assertThat(response.getBody().getError()).isEqualTo("INVALID_REQUEST_PARAMETER");
        assertThat(response.getBody().getMessage()).isEqualTo("Invalid value for parameter 'candidateId'");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
    }

    @Test
    void handleUnreadableBody_returns400WithMalformedBodyMessage() {
        HttpMessageNotReadableException ex = new HttpMessageNotReadableException(
                "JSON parse error", new MockHttpInputMessage("bad json".getBytes()));

        ResponseEntity<ApiErrorResponse> response = handler.handleUnreadableBody(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(400);
        assertThat(response.getBody().getError()).isEqualTo("MALFORMED_REQUEST_BODY");
        assertThat(response.getBody().getMessage()).isEqualTo("Request body is missing or malformed");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
    }

    @Test
    void handleDataIntegrityViolation_returns409Conflict() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException("Duplicate key violation");

        ResponseEntity<ApiErrorResponse> response = handler.handleDataIntegrityViolation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(409);
        assertThat(response.getBody().getError()).isEqualTo("DATA_INTEGRITY_VIOLATION");
        assertThat(response.getBody().getMessage()).isEqualTo("The request conflicts with existing data");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
    }

    @Test
    void handleUnexpected_returns500WithoutLeakingDetails() {
        RuntimeException ex = new RuntimeException("Sensitive database stack trace or internal details");

        ResponseEntity<ApiErrorResponse> response = handler.handleUnexpected(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(500);
        assertThat(response.getBody().getError()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.getBody().getMessage()).isEqualTo("An unexpected error occurred");
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/candidates/123");
        assertThat(response.getBody().getDetails()).isEmpty();
        assertThat(response.getBody().getMessage()).doesNotContain("Sensitive");
        assertThat(response.getBody().getMessage()).doesNotContain("database");
    }

    @Test
    void build_withNullRequest_usesEmptyPath() {
        CandidateNotFoundException ex = new CandidateNotFoundException("Candidate not found: 99");

        ResponseEntity<ApiErrorResponse> response = handler.handleCandidateNotFound(ex, null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getPath()).isEmpty();
    }
}
