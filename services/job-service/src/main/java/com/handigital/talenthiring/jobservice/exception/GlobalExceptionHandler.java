package com.handigital.talenthiring.jobservice.exception;

import com.handigital.talenthiring.jobservice.dto.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        // @PreAuthorize rejection — the caller IS authenticated (otherwise
        // InsufficientAuthenticationException fires instead), they just lack
        // the required job.manage/job.approve authority. 403, never 401.
        return build(HttpStatus.FORBIDDEN, "PERMISSION_DENIED",
                "You do not have permission to perform this action.", request, List.of());
    }

    @ExceptionHandler(InsufficientAuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> handleInsufficientAuth(InsufficientAuthenticationException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "AUTH_ERROR", "Not authenticated.", request, List.of());
    }

    @ExceptionHandler(JobNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleJobNotFound(JobNotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(JobVersionNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleJobVersionNotFound(JobVersionNotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "JOB_VERSION_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(JobRecruiterNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleJobRecruiterNotFound(JobRecruiterNotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "JOB_RECRUITER_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidJobStatusTransitionException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidStatusTransition(InvalidJobStatusTransitionException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "INVALID_STATUS_TRANSITION", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(JobNotEditableException.class)
    public ResponseEntity<ApiErrorResponse> handleJobNotEditable(JobNotEditableException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "JOB_NOT_EDITABLE", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(DuplicateRecruiterAssignmentException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicateRecruiter(DuplicateRecruiterAssignmentException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "DUPLICATE_RECRUITER_ASSIGNMENT", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidRequestParameterException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidRequestParameter(InvalidRequestParameterException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_PARAMETER", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgument(IllegalArgumentException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_PARAMETER", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(DownstreamDataUnavailableException.class)
    public ResponseEntity<ApiErrorResponse> handleDownstreamDataUnavailable(DownstreamDataUnavailableException ex,
                                                                            HttpServletRequest request) {
        log.error("Downstream data unavailable on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.BAD_GATEWAY, "DOWNSTREAM_UNAVAILABLE",
                "Data from a dependent service could not be obtained. Please try again shortly.", request, List.of());
    }

    @ExceptionHandler(ExternalServiceException.class)
    public ResponseEntity<ApiErrorResponse> handleExternalServiceException(ExternalServiceException ex, HttpServletRequest request) {
        log.error("External service call failed on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "A dependent service could not be reached. Please try again shortly.", request, List.of());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingHeader(MissingRequestHeaderException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "MISSING_REQUIRED_HEADER", "Missing required header: " + ex.getHeaderName(), request, List.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<String> details = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .toList();
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", request, details);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        String message = "Invalid value for parameter '" + ex.getName() + "'";
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_PARAMETER", message, request, List.of());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableBody(HttpMessageNotReadableException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST_BODY", "Request body is missing or malformed", request, List.of());
    }

    // Unmapped paths and methods (e.g. the retired approval actions) are a
    // client error, not an "unexpected" 500 from the catch-all below.
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNoResource(NoResourceFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "NOT_FOUND", "No endpoint " + request.getMethod() + " "
                + request.getRequestURI(), request, List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "Method " + request.getMethod()
                + " is not supported for " + request.getRequestURI(), request, List.of());
    }

    @ExceptionHandler(JobOptionNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleJobOptionNotFound(JobOptionNotFoundException ex,
                                                                    HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "JOB_OPTION_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(JobOptionConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleJobOptionConflict(JobOptionConflictException ex,
                                                                    HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, ex.getErrorCode(), ex.getMessage(), request, ex.getDetails());
    }

    @ExceptionHandler(org.springframework.orm.ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ApiErrorResponse> handleOptimisticLock(Exception ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, JobOptionConflictException.STALE_VERSION,
                "The record was changed by someone else. Reload it and try again.", request, List.of());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(DataIntegrityViolationException ex, HttpServletRequest request) {
        log.warn("Data integrity violation on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.CONFLICT, "DATA_INTEGRITY_VIOLATION", "The request conflicts with existing data", request, List.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred", request, List.of());
    }

    private ResponseEntity<ApiErrorResponse> build(HttpStatus status, String errorCode, String message,
                                                     HttpServletRequest request, List<String> details) {
        ApiErrorResponse body = new ApiErrorResponse(status.value(), errorCode, message, request.getRequestURI(), details);
        return ResponseEntity.status(status).body(body);
    }
}
