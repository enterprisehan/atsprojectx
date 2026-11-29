package com.handigital.talenthiring.interviewservice.exception;

import com.handigital.talenthiring.interviewservice.dto.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;

/** Same error envelope and codes as job-service's GlobalExceptionHandler. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        // @PreAuthorize rejection — the caller IS authenticated, they just lack
        // the required interview.* / candidate.view authority. 403, never 401.
        return build(HttpStatus.FORBIDDEN, "PERMISSION_DENIED",
                "You do not have permission to perform this action.", request, List.of());
    }

    @ExceptionHandler(InterviewPermissionDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleInterviewPermissionDenied(InterviewPermissionDeniedException ex,
                                                                             HttpServletRequest request) {
        return build(HttpStatus.FORBIDDEN, "PERMISSION_DENIED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(ApplicationAccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleApplicationAccessDenied(ApplicationAccessDeniedException ex,
                                                                           HttpServletRequest request) {
        return build(HttpStatus.FORBIDDEN, "PERMISSION_DENIED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InsufficientAuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> handleInsufficientAuth(InsufficientAuthenticationException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "AUTH_ERROR", "Not authenticated.", request, List.of());
    }

    @ExceptionHandler(InterviewNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleInterviewNotFound(InterviewNotFoundException ex,
                                                                      HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "INTERVIEW_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(FeedbackNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleFeedbackNotFound(FeedbackNotFoundException ex,
                                                                    HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "FEEDBACK_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(PanelOutcomeConflictException.class)
    public ResponseEntity<ApiErrorResponse> handlePanelOutcomeConflict(PanelOutcomeConflictException ex,
                                                                        HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, ex.getCode(), ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(ApplicationNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleApplicationNotFound(ApplicationNotFoundException ex,
                                                                        HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "APPLICATION_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidScheduleException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidSchedule(InvalidScheduleException ex,
                                                                    HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidInterviewRequestException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidInterviewRequest(InvalidInterviewRequestException ex,
                                                                            HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_PARAMETER", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidCancellationException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidCancellation(InvalidCancellationException ex,
                                                                        HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "INVALID_CANCELLATION", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(ExternalServiceException.class)
    public ResponseEntity<ApiErrorResponse> handleExternalServiceException(ExternalServiceException ex,
                                                                             HttpServletRequest request) {
        log.error("External service call failed on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "A dependent service could not be reached. Please try again shortly.", request, List.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex,
                                                               HttpServletRequest request) {
        List<String> details = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getDefaultMessage())
                .toList();
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", request, details);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                                 HttpServletRequest request) {
        String message = "Invalid value for parameter '" + ex.getName() + "'";
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_PARAMETER", message, request, List.of());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingParameter(MissingServletRequestParameterException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_PARAMETER",
                "Missing required parameter '" + ex.getParameterName() + "'", request, List.of());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableBody(HttpMessageNotReadableException ex,
                                                                   HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST_BODY", "Request body is missing or malformed",
                request, List.of());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(DataIntegrityViolationException ex,
                                                                           HttpServletRequest request) {
        log.warn("Data integrity violation on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.CONFLICT, "DATA_INTEGRITY_VIOLATION", "The request conflicts with existing data",
                request, List.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred",
                request, List.of());
    }

    private ResponseEntity<ApiErrorResponse> build(HttpStatus status, String errorCode, String message,
                                                     HttpServletRequest request, List<String> details) {
        ApiErrorResponse body = new ApiErrorResponse(status.value(), errorCode, message, request.getRequestURI(),
                details);
        return ResponseEntity.status(status).body(body);
    }
}
