package com.handigital.talenthiring.applicationservice.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApplicationNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(
            ApplicationNotFoundException exception
    ) {

        Map<String, Object> body =
                new LinkedHashMap<>();

        body.put(
                "timestamp",
                OffsetDateTime.now()
        );

        body.put(
                "status",
                HttpStatus.NOT_FOUND.value()
        );

        body.put(
                "error",
                "Not Found"
        );

        body.put(
                "message",
                exception.getMessage()
        );

        return ResponseEntity
                .status(HttpStatus.NOT_FOUND)
                .body(body);
    }

    @ExceptionHandler(QueueNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleQueueNotFound(
            QueueNotFoundException exception
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", OffsetDateTime.now());
        body.put("status", HttpStatus.NOT_FOUND.value());
        body.put("error", "Not Found");
        body.put("message", exception.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }

    @ExceptionHandler(
            ApplicationPermissionDeniedException.class
    )
    public ResponseEntity<Map<String, Object>>
    handlePermissionDenied(
            ApplicationPermissionDeniedException exception
    ) {

        Map<String, Object> body =
                new LinkedHashMap<>();

        body.put(
                "timestamp",
                OffsetDateTime.now()
        );

        body.put(
                "status",
                HttpStatus.FORBIDDEN.value()
        );

        body.put(
                "error",
                "Forbidden"
        );

        body.put(
                "message",
                exception.getMessage()
        );

        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)
                .body(body);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException exception) {
        // @PreAuthorize rejection — the caller IS authenticated (otherwise
        // InsufficientAuthenticationException fires instead), they just lack
        // the required authority. Must stay 403, never 401.
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body(
                HttpStatus.FORBIDDEN, "Forbidden", "You do not have permission to perform this action."));
    }

    @ExceptionHandler(InsufficientAuthenticationException.class)
    public ResponseEntity<Map<String, Object>> handleInsufficientAuth(InsufficientAuthenticationException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(body(
                HttpStatus.UNAUTHORIZED, "Unauthorized", "Not authenticated."));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body(
                HttpStatus.BAD_REQUEST, "Bad Request", exception.getMessage()));
    }

    @ExceptionHandler(InvalidApplicationReferenceException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidReference(InvalidApplicationReferenceException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body(
                HttpStatus.BAD_REQUEST, "Bad Request", exception.getMessage()));
    }

    @ExceptionHandler(ExternalServiceException.class)
    public ResponseEntity<Map<String, Object>> handleExternalServiceException(ExternalServiceException exception) {
        log.error("External service call failed", exception);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body(
                HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable",
                "A dependent service could not be reached. Please try again shortly."));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException exception) {
        List<String> details = exception.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .toList();
        Map<String, Object> body = body(HttpStatus.BAD_REQUEST, "Bad Request", "Validation failed");
        body.put("details", details);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body(
                HttpStatus.BAD_REQUEST, "Bad Request", "Invalid value for parameter '" + exception.getName() + "'"));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleDataIntegrityViolation(DataIntegrityViolationException exception) {
        // The partial unique index (V7) is the DB-level backstop against a
        // duplicate-application race the app-level pre-check can miss.
        log.warn("Data integrity violation", exception);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body(
                HttpStatus.CONFLICT, "Conflict", "The request conflicts with existing data"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception exception) {
        log.error("Unhandled exception", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body(
                HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", "An unexpected error occurred"));
    }

    // --- internal service boundary (/internal/**) ---------------------------

    @ExceptionHandler(ServiceTokenBindingException.class)
    public ResponseEntity<Map<String, Object>> handleServiceTokenBinding(ServiceTokenBindingException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body(
                HttpStatus.FORBIDDEN, "SERVICE_TOKEN_BINDING_MISMATCH", ex.getMessage()));
    }

    @ExceptionHandler(HiringOutcomeConflictException.class)
    public ResponseEntity<Map<String, Object>> handleHiringOutcomeConflict(HiringOutcomeConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body(
                HttpStatus.CONFLICT, ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(OfferOutcomeConflictException.class)
    public ResponseEntity<Map<String, Object>> handleOfferOutcomeConflict(OfferOutcomeConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body(
                HttpStatus.CONFLICT, ex.getCode(), ex.getMessage()));
    }

    @ExceptionHandler(InterviewPanelOutcomeConflictException.class)
    public ResponseEntity<Map<String, Object>> handleInterviewPanelOutcomeConflict(
            InterviewPanelOutcomeConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body(
                HttpStatus.CONFLICT, ex.getCode(), ex.getMessage()));
    }

    private Map<String, Object> body(HttpStatus status, String error, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", OffsetDateTime.now());
        body.put("status", status.value());
        body.put("error", error);
        body.put("message", message);
        return body;
    }

    @ExceptionHandler({
            InvalidStatusTransitionException.class,
            DuplicateApplicationException.class
    })
    public ResponseEntity<Map<String, Object>>
    handleBadRequest(
            RuntimeException exception
    ) {

        Map<String, Object> body =
                new LinkedHashMap<>();

        body.put(
                "timestamp",
                OffsetDateTime.now()
        );

        body.put(
                "status",
                HttpStatus.BAD_REQUEST.value()
        );

        body.put(
                "error",
                "Bad Request"
        );

        body.put(
                "message",
                exception.getMessage()
        );

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(body);
    }

    @ExceptionHandler(com.handigital.talenthiring.applicationservice.document.exception.DocumentNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleDocumentNotFound(
            com.handigital.talenthiring.applicationservice.document.exception.DocumentNotFoundException exception
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", OffsetDateTime.now());
        body.put("status", HttpStatus.NOT_FOUND.value());
        body.put("error", "Not Found");
        body.put("message", exception.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
    }

    @ExceptionHandler(InvalidPublicTokenException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidPublicToken(
            InvalidPublicTokenException exception
    ) {
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(Map.of(
                        "message", exception.getMessage()
                ));
    }
}