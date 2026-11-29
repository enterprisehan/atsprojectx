"""Exceptions and handlers."""
from app.exception.exceptions import (
    AppException,
    AuthException,
    ExternalServiceException,
    ForbiddenException,
    NotFoundException,
    ValidationException,
)
from app.exception.handlers import register_exception_handlers

__all__ = [
    "AppException",
    "AuthException",
    "ForbiddenException",
    "NotFoundException",
    "ValidationException",
    "ExternalServiceException",
    "register_exception_handlers",
]
