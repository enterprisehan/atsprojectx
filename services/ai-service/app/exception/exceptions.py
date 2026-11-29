"""Centralized application domain exceptions."""
from __future__ import annotations

from typing import List, Optional


class AppException(Exception):
    """Base exception for application errors mapped to HTTP error responses."""

    def __init__(
        self,
        message: str,
        error_code: str = "INTERNAL_SERVER_ERROR",
        status_code: int = 500,
        details: Optional[List[str]] = None,
    ) -> None:
        super().__init__(message)
        self.message = message
        self.error_code = error_code
        self.status_code = status_code
        self.details = details or []


class AuthException(AppException):
    """Raised when authentication fails (missing, invalid, or expired token)."""

    def __init__(
        self,
        message: str = "Invalid or expired authentication token",
        error_code: str = "UNAUTHORIZED",
        details: Optional[List[str]] = None,
    ) -> None:
        super().__init__(
            message=message,
            error_code=error_code,
            status_code=401,
            details=details,
        )


class ForbiddenException(AppException):
    """Raised when the caller lacks required permissions or tenant mismatch occurs."""

    def __init__(
        self,
        message: str = "Access denied",
        error_code: str = "PERMISSION_DENIED",
        details: Optional[List[str]] = None,
    ) -> None:
        super().__init__(
            message=message,
            error_code=error_code,
            status_code=403,
            details=details,
        )


class NotFoundException(AppException):
    """Raised when a requested resource does not exist."""

    def __init__(
        self,
        message: str = "Resource not found",
        error_code: str = "NOT_FOUND",
        details: Optional[List[str]] = None,
    ) -> None:
        super().__init__(
            message=message,
            error_code=error_code,
            status_code=404,
            details=details,
        )


class ValidationException(AppException):
    """Raised when business validation or file structure parsing fails."""

    def __init__(
        self,
        message: str = "Validation failed",
        error_code: str = "VALIDATION_FAILED",
        details: Optional[List[str]] = None,
    ) -> None:
        super().__init__(
            message=message,
            error_code=error_code,
            status_code=422,
            details=details,
        )


class ExternalServiceException(AppException):
    """Raised when a downstream microservice call fails."""

    def __init__(
        self,
        message: str = "A dependent service could not be reached. Please try again shortly.",
        error_code: str = "SERVICE_UNAVAILABLE",
        status_code: int = 503,
        details: Optional[List[str]] = None,
    ) -> None:
        super().__init__(
            message=message,
            error_code=error_code,
            status_code=status_code,
            details=details,
        )


class RateLimitException(AppException):
    """Raised when a caller exceeds the AI endpoint request budget."""

    def __init__(
        self,
        retry_after_seconds: int,
        message: str = "Too many requests. Please wait a moment and try again.",
        error_code: str = "TOO_MANY_REQUESTS",
    ) -> None:
        super().__init__(
            message=message,
            error_code=error_code,
            status_code=429,
        )
        self.retry_after_seconds = max(1, int(retry_after_seconds))
