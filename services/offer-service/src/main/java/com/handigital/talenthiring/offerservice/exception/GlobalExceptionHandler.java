package com.handigital.talenthiring.offerservice.exception;

import com.handigital.talenthiring.offerservice.dto.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;

/**
 * Same error envelope and codes as interview-service's / job-service's
 * GlobalExceptionHandler. Downstream-service failures reuse those existing
 * codes; offer-specific business codes are added with the API later.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        // @PreAuthorize rejection — the caller IS authenticated, they just lack
        // the required offer.* authority. 403, never 401.
        return build(HttpStatus.FORBIDDEN, "PERMISSION_DENIED",
                "You do not have permission to perform this action.", request, List.of());
    }

    @ExceptionHandler(InsufficientAuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> handleInsufficientAuth(InsufficientAuthenticationException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "AUTH_ERROR", "Not authenticated.", request, List.of());
    }

    // --- offers ------------------------------------------------------------

    @ExceptionHandler(OfferNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleOfferNotFound(OfferNotFoundException ex,
                                                                  HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "OFFER_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidOfferRequestException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidOfferRequest(InvalidOfferRequestException ex,
                                                                        HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_PARAMETER", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(EmploymentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleEmploymentTypeMismatch(EmploymentTypeMismatchException ex,
                                                                           HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "EMPLOYMENT_TYPE_MISMATCH", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(RateCardTrackRequiredException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardTrackRequired(RateCardTrackRequiredException ex,
                                                                          HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "RATE_CARD_TRACK_REQUIRED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(ApplicationNotEligibleForOfferException.class)
    public ResponseEntity<ApiErrorResponse> handleApplicationNotEligible(ApplicationNotEligibleForOfferException ex,
                                                                           HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "APPLICATION_NOT_ELIGIBLE", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(DuplicateOfferException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicateOffer(DuplicateOfferException ex,
                                                                   HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "DUPLICATE_OFFER", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidOfferTransitionException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidTransition(InvalidOfferTransitionException ex,
                                                                      HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "INVALID_OFFER_TRANSITION", ex.getMessage(), request, List.of());
    }

    // --- rate cards ----------------------------------------------------------

    @ExceptionHandler(RateCardNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardNotFound(RateCardNotFoundException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "RATE_CARD_NOT_FOUND", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidRateCardRequestException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidRateCardRequest(InvalidRateCardRequestException ex,
                                                                           HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(RateCardOfferNotEligibleException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardOfferNotEligible(RateCardOfferNotEligibleException ex,
                                                                             HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_CONTENT, "OFFER_NOT_ELIGIBLE", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(RateCardApplicationNotEligibleException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardApplicationNotEligible(
            RateCardApplicationNotEligibleException ex, HttpServletRequest request) {
        return build(HttpStatus.UNPROCESSABLE_CONTENT, "APPLICATION_NOT_ELIGIBLE", ex.getMessage(), request,
                List.of());
    }

    @ExceptionHandler(DuplicateRateCardException.class)
    public ResponseEntity<ApiErrorResponse> handleDuplicateRateCard(DuplicateRateCardException ex,
                                                                      HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "DUPLICATE_RATE_CARD", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(RateCardNotEditableException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardNotEditable(RateCardNotEditableException ex,
                                                                        HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "RATE_CARD_NOT_EDITABLE", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidRateCardTransitionException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidRateCardTransition(InvalidRateCardTransitionException ex,
                                                                              HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "INVALID_RATE_CARD_TRANSITION", ex.getMessage(), request, List.of());
    }

    // --- public offer link -------------------------------------------------
    // Never 401: the frontend treats 401 as an expired staff session. Messages
    // are fixed text — no JWT parser detail, no token, no hint whether an offer exists.

    @ExceptionHandler(PublicTokenMissingException.class)
    public ResponseEntity<ApiErrorResponse> handlePublicTokenMissing(PublicTokenMissingException ex,
                                                                       HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "PUBLIC_TOKEN_MISSING", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidPublicTokenException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidPublicToken(InvalidPublicTokenException ex,
                                                                       HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "PUBLIC_TOKEN_INVALID", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(PublicTokenExpiredException.class)
    public ResponseEntity<ApiErrorResponse> handlePublicTokenExpired(PublicTokenExpiredException ex,
                                                                       HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "PUBLIC_TOKEN_EXPIRED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(InvalidOfferDecisionException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidDecision(InvalidOfferDecisionException ex,
                                                                    HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "INVALID_DECISION", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(OfferWithdrawnException.class)
    public ResponseEntity<ApiErrorResponse> handleOfferWithdrawn(OfferWithdrawnException ex,
                                                                   HttpServletRequest request) {
        return build(HttpStatus.GONE, "OFFER_WITHDRAWN", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(OfferAlreadyRespondedException.class)
    public ResponseEntity<ApiErrorResponse> handleAlreadyResponded(OfferAlreadyRespondedException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "OFFER_ALREADY_RESPONDED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(OfferExpiredException.class)
    public ResponseEntity<ApiErrorResponse> handleOfferExpired(OfferExpiredException ex,
                                                                 HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "OFFER_EXPIRED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(OfferNotPendingException.class)
    public ResponseEntity<ApiErrorResponse> handleOfferNotPending(OfferNotPendingException ex,
                                                                    HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "OFFER_NOT_PENDING", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(RateCardAlreadyRespondedException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardAlreadyResponded(RateCardAlreadyRespondedException ex,
                                                                            HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "RATE_CARD_ALREADY_RESPONDED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(RateCardExpiredException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardExpired(RateCardExpiredException ex,
                                                                   HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "RATE_CARD_EXPIRED", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(RateCardNotSentException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardNotSent(RateCardNotSentException ex,
                                                                  HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "RATE_CARD_NOT_SENT", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(RateCardWithdrawnException.class)
    public ResponseEntity<ApiErrorResponse> handleRateCardWithdrawn(RateCardWithdrawnException ex,
                                                                    HttpServletRequest request) {
        return build(HttpStatus.GONE, "RATE_CARD_WITHDRAWN", ex.getMessage(), request, List.of());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleDataIntegrityViolation(DataIntegrityViolationException ex,
                                                                           HttpServletRequest request) {
        // Logged only: the SQL/constraint detail never reaches the caller.
        log.warn("Data integrity violation on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.CONFLICT, "DATA_INTEGRITY_VIOLATION", "The request conflicts with existing data",
                request, List.of());
    }

    // --- downstream services ---------------------------------------------
    // Responses carry fixed text only: never a URL, host, downstream body or stack trace.

    @ExceptionHandler(ExternalResourceNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleExternalNotFound(ExternalResourceNotFoundException ex,
                                                                     HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "NOT_FOUND",
                ex.getResourceType() + " " + ex.getResourceId() + " was not found.", request, List.of());
    }

    @ExceptionHandler(ExternalServiceAuthenticationException.class)
    public ResponseEntity<ApiErrorResponse> handleExternalAuthentication(ExternalServiceAuthenticationException ex,
                                                                           HttpServletRequest request) {
        log.warn("{} on {} {}", ex.getMessage(), request.getMethod(), request.getRequestURI());
        return build(HttpStatus.UNAUTHORIZED, "AUTH_ERROR", "Not authenticated.", request, List.of());
    }

    @ExceptionHandler(ExternalServiceAccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleExternalAccessDenied(ExternalServiceAccessDeniedException ex,
                                                                         HttpServletRequest request) {
        return build(HttpStatus.FORBIDDEN, "PERMISSION_DENIED",
                "You do not have permission to perform this action.", request, List.of());
    }

    @ExceptionHandler(ExternalTenantMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleExternalTenantMismatch(ExternalTenantMismatchException ex,
                                                                           HttpServletRequest request) {
        // Same answer as any other refusal — never confirms the other tenant's data exists.
        log.warn("{} on {} {}", ex.getMessage(), request.getMethod(), request.getRequestURI());
        return build(HttpStatus.FORBIDDEN, "PERMISSION_DENIED",
                "You do not have permission to perform this action.", request, List.of());
    }

    @ExceptionHandler({ExternalServiceUnavailableException.class, InvalidExternalResponseException.class})
    public ResponseEntity<ApiErrorResponse> handleExternalServiceFailure(ExternalServiceException ex,
                                                                           HttpServletRequest request) {
        log.error("External service call failed on {} {}", request.getMethod(), request.getRequestURI(), ex);
        return build(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                "A dependent service could not be reached. Please try again shortly.", request, List.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNoResource(NoResourceFoundException ex,
                                                               HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "NOT_FOUND", "Resource not found", request, List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                                       HttpServletRequest request) {
        return build(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED",
                "Request method '" + ex.getMethod() + "' is not supported", request, List.of());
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

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        // Logged server-side only; the response never carries a stack trace.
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
