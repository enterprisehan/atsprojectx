package com.handigital.talenthiring.documentservice.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

/**
 * Same {@code {timestamp, status, error, message}} response shape as
 * application-service's own {@code GlobalExceptionHandler} — this service's
 * only caller (application-service) and its tests already expect that shape.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(DocumentNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleDocumentNotFound(DocumentNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(body(HttpStatus.NOT_FOUND, "Not Found", exception.getMessage()));
    }

    @ExceptionHandler(DocumentAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleDocumentAccessDenied(DocumentAccessDeniedException exception) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(body(HttpStatus.FORBIDDEN, "Forbidden", exception.getMessage()));
    }

    @ExceptionHandler(DuplicateDocumentException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateDocument(DuplicateDocumentException exception) {
        Map<String, Object> body = body(HttpStatus.CONFLICT, "Conflict", exception.getMessage());
        body.put("code", DuplicateDocumentException.CODE);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /**
     * Same 409 as a duplicate, but retryable: nothing was stored and the other
     * upload may still fail.
     */
    @ExceptionHandler(DocumentUploadInProgressException.class)
    public ResponseEntity<Map<String, Object>> handleUploadInProgress(DocumentUploadInProgressException exception) {
        Map<String, Object> body = body(HttpStatus.CONFLICT, "Conflict", exception.getMessage());
        body.put("code", DocumentUploadInProgressException.CODE);
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .header("Retry-After", "1")
                .body(body);
    }

    /** Fail closed: the scanner gave no verdict, nothing was stored, the caller may retry. */
    @ExceptionHandler(ScanUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleScanUnavailable(ScanUnavailableException exception) {
        log.warn("Upload refused: malware scanner unavailable ({})", exception.getMessage());
        Map<String, Object> body = body(HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable",
                "The file could not be scanned; try again later");
        body.put("code", ScanUnavailableException.CODE);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header("Retry-After", "30")
                .body(body);
    }

    /** The signature stays in the server log (ApplicationResumeIntake); the caller learns only the outcome. */
    @ExceptionHandler(MalwareDetectedException.class)
    public ResponseEntity<Map<String, Object>> handleMalwareDetected(MalwareDetectedException exception) {
        Map<String, Object> body = body(HttpStatus.UNPROCESSABLE_CONTENT, "Unprocessable Content", exception.getMessage());
        body.put("code", MalwareDetectedException.CODE);
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(body);
    }

    @ExceptionHandler(UnsupportedDocumentContentException.class)
    public ResponseEntity<Map<String, Object>> handleUnsupportedContent(UnsupportedDocumentContentException exception) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(body(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type", exception.getMessage()));
    }

    @ExceptionHandler(DocumentTooLargeException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(DocumentTooLargeException exception) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(body(HttpStatus.CONTENT_TOO_LARGE, "Content Too Large", exception.getMessage()));
    }

    @ExceptionHandler(DocumentStorageException.class)
    public ResponseEntity<Map<String, Object>> handleDocumentStorage(DocumentStorageException exception) {
        log.error("Document storage failure", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(body(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", exception.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(body(HttpStatus.BAD_REQUEST, "Bad Request", exception.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalState(IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(body(HttpStatus.UNAUTHORIZED, "Unauthorized", exception.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException exception) {
        // Spring Security method-security rejection (kept for defense in
        // depth even though DocumentServiceImpl's own ownerType-aware checks
        // — see DocumentOwnerAuthorization — now throw DocumentAccessDeniedException
        // instead, handled separately below). Either way: the caller IS
        // authenticated, they just lack the required authority. 403, never 401.
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(body(HttpStatus.FORBIDDEN, "Forbidden", "You do not have permission to perform this action."));
    }

    @ExceptionHandler(InsufficientAuthenticationException.class)
    public ResponseEntity<Map<String, Object>> handleInsufficientAuth(InsufficientAuthenticationException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(body(HttpStatus.UNAUTHORIZED, "Unauthorized", "Not authenticated."));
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

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception exception) {
        log.error("Unhandled exception", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(body(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", "An unexpected error occurred"));
    }

    private Map<String, Object> body(HttpStatus status, String error, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", OffsetDateTime.now());
        body.put("status", status.value());
        body.put("error", error);
        body.put("message", message);
        return body;
    }
}
