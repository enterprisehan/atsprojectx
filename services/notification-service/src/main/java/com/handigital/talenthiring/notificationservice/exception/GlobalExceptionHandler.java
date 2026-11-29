package com.handigital.talenthiring.notificationservice.exception;

import com.handigital.talenthiring.notificationservice.dto.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Same error envelope and codes as offer-service / interview-service. Every
 * error the intake endpoint can raise is answered here as JSON, directly —
 * never via response.sendError, whose /error forward the fallback security
 * chain would deny (turning a 400 into a 401). Responses never carry SQL,
 * stack traces, token details or submitted values.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // --- service-token boundary --------------------------------------------

    @ExceptionHandler(ServiceTokenBindingException.class)
    public ResponseEntity<ApiErrorResponse> handleBinding(ServiceTokenBindingException ex, HttpServletRequest request) {
        return build(HttpStatus.FORBIDDEN, "SERVICE_TOKEN_BINDING_MISMATCH", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return build(HttpStatus.FORBIDDEN, "PERMISSION_DENIED",
                "This service is not allowed to perform this action.", request, List.of());
    }

    @ExceptionHandler(InsufficientAuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> handleInsufficientAuth(InsufficientAuthenticationException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "AUTH_ERROR", "Not authenticated.", request, List.of());
    }

    // --- intake ------------------------------------------------------------

    @ExceptionHandler(InvalidNotificationRequestException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidRequest(InvalidNotificationRequestException ex,
                                                                   HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", request, ex.getDetails());
    }

    @ExceptionHandler(NotificationIdempotencyConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleIdempotencyConflict(NotificationIdempotencyConflictException ex,
                                                                        HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "NOTIFICATION_IDEMPOTENCY_CONFLICT", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(DataIntegrityViolationException ex,
                                                                           HttpServletRequest request) {
        log.warn("Data integrity violation on {} {}", request.getMethod(), request.getRequestURI());
        return build(HttpStatus.CONFLICT, "DATA_INTEGRITY_VIOLATION", "The request conflicts with existing data",
                request, List.of());
    }

    // --- request shape -----------------------------------------------------

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex,
                                                               HttpServletRequest request) {
        List<String> details = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getDefaultMessage())
                .sorted()
                .toList();
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", request, details);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleNotReadable(HttpMessageNotReadableException ex,
                                                                HttpServletRequest request) {
        // Well-formed JSON of the wrong shape is a validation failure; anything
        // else (broken JSON, empty body) is a malformed body.
        for (Throwable cause = ex.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof UnrecognizedPropertyException unknown) {
                return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", request,
                        List.of("Unknown property '" + unknown.getPropertyName() + "'" + at(unknown)));
            }
            if (cause instanceof MismatchedInputException mismatch) {
                return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", request,
                        List.of("Invalid value for '" + path(mismatch) + "'"));
            }
        }
        return build(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST_BODY", "Request body is missing or malformed",
                request, List.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMediaType(HttpMediaTypeNotSupportedException ex,
                                                              HttpServletRequest request) {
        return build(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                "Content-Type must be application/json", request, List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                                       HttpServletRequest request) {
        return build(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "Method not allowed", request, List.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNoResource(NoResourceFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found", request, List.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected error occurred",
                request, List.of());
    }

    private static String at(JacksonException exception) {
        String path = parentPath(exception);
        return path.isEmpty() ? "" : " in '" + path + "'";
    }

    /** The full property path of the failing value, e.g. recipient.type or secureLinks.review. */
    private static String path(JacksonException exception) {
        return exception.getPath().stream()
                .map(reference -> reference.getPropertyName() != null
                        ? reference.getPropertyName()
                        : "[" + reference.getIndex() + "]")
                .collect(Collectors.joining("."));
    }

    /** The path up to, not including, the unknown property itself. */
    private static String parentPath(JacksonException exception) {
        List<JacksonException.Reference> references = exception.getPath();
        return references.subList(0, Math.max(0, references.size() - 1)).stream()
                .map(reference -> reference.getPropertyName() != null
                        ? reference.getPropertyName()
                        : "[" + reference.getIndex() + "]")
                .collect(Collectors.joining("."));
    }

    private static ResponseEntity<ApiErrorResponse> build(HttpStatus status, String errorCode, String message,
                                                          HttpServletRequest request, List<String> details) {
        return ResponseEntity.status(status)
                .body(new ApiErrorResponse(status.value(), errorCode, message, request.getRequestURI(), details));
    }
}
