"""Global exception handlers translating errors into standard ApiErrorResponse."""
from __future__ import annotations

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

from app.core.logging import get_logger
from app.dto.response.error_response import ApiErrorResponse
from app.exception.exceptions import AppException, RateLimitException

logger = get_logger(__name__)


def register_exception_handlers(app: FastAPI) -> None:
    """Registers standard exception handlers with the FastAPI application."""

    @app.exception_handler(AppException)
    async def handle_app_exception(request: Request, exc: AppException) -> JSONResponse:
        if exc.status_code >= 500:
            logger.error("App exception on %s %s: %s", request.method, request.url.path, exc.message)
        elif exc.status_code == 409:
            logger.warning("State conflict on %s %s: %s", request.method, request.url.path, exc.message)
        elif exc.status_code in (401, 403):
            pass  # Security exclusions: no application logging for auth failures
        elif exc.status_code in (400, 404):
            logger.debug("Client error (%d) on %s %s: %s", exc.status_code, request.method, request.url.path, exc.message)

        error_dto = ApiErrorResponse(
            status=exc.status_code,
            error=exc.error_code,
            message=exc.message,
            path=request.url.path,
            details=exc.details,
        )
        return JSONResponse(
            status_code=exc.status_code,
            content=error_dto.model_dump(),
        )

    @app.exception_handler(RateLimitException)
    async def handle_rate_limit_exception(request: Request, exc: RateLimitException) -> JSONResponse:
        logger.warning("Rate limit exceeded on %s %s: %s", request.method, request.url.path, exc.message)
        error_dto = ApiErrorResponse(
            status=exc.status_code,
            error=exc.error_code,
            message=exc.message,
            path=request.url.path,
            details=exc.details,
        )
        return JSONResponse(
            status_code=exc.status_code,
            content=error_dto.model_dump(),
            headers={"Retry-After": str(exc.retry_after_seconds)},
        )

    @app.exception_handler(RequestValidationError)
    async def handle_validation_error(request: Request, exc: RequestValidationError) -> JSONResponse:
        details = [
            f"{'.'.join(str(loc) for loc in err['loc'])}: {err['msg']}"
            for err in exc.errors()
        ]
        logger.debug("Validation error on %s %s: %s", request.method, request.url.path, details)
        error_dto = ApiErrorResponse(
            status=422,
            error="VALIDATION_FAILED",
            message="Request validation failed",
            path=request.url.path,
            details=details,
        )
        return JSONResponse(
            status_code=422,
            content=error_dto.model_dump(),
        )

    @app.exception_handler(StarletteHTTPException)
    async def handle_http_exception(request: Request, exc: StarletteHTTPException) -> JSONResponse:
        error_code = "NOT_FOUND" if exc.status_code == 404 else f"HTTP_{exc.status_code}"
        message = str(exc.detail) if exc.detail else "HTTP request error"
        error_dto = ApiErrorResponse(
            status=exc.status_code,
            error=error_code,
            message=message,
            path=request.url.path,
            details=[],
        )
        return JSONResponse(
            status_code=exc.status_code,
            content=error_dto.model_dump(),
        )

    @app.exception_handler(Exception)
    async def handle_unhandled_exception(request: Request, exc: Exception) -> JSONResponse:
        logger.exception("Unhandled error on %s %s: %s", request.method, request.url.path, exc)
        error_dto = ApiErrorResponse(
            status=500,
            error="INTERNAL_SERVER_ERROR",
            message="An unexpected server error occurred.",
            path=request.url.path,
            details=[],
        )
        return JSONResponse(
            status_code=500,
            content=error_dto.model_dump(),
        )
