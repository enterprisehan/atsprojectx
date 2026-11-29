"""Talent Hiring AI Service — Application entry point."""
from __future__ import annotations

import re
import time
import uuid
from contextlib import asynccontextmanager
from typing import AsyncGenerator

import uvicorn
from fastapi import FastAPI, Request, Response
from fastapi.middleware.cors import CORSMiddleware
from starlette.middleware.base import BaseHTTPMiddleware

from app.api.controllers import (
    auth_test_router,
    health_router,
    market_salary_router,
    match_router,
    questions_router,
    resume_router,
)
from app.config.settings import get_settings
from app.core.body_limit import RequestBodyLimitMiddleware
from app.core.logging import (
    configure_logging,
    get_logger,
    correlation_id_ctx,
    tenant_id_ctx,
    user_id_ctx,
    user_role_ctx,
    http_method_ctx,
    api_endpoint_ctx,
    http_status_ctx,
    duration_ms_ctx,
)
from app.exception.handlers import register_exception_handlers

logger = get_logger(__name__)

VALID_CORRELATION_REGEX = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$")


class CorrelationIdMiddleware(BaseHTTPMiddleware):
    """Middleware that assigns or propagates an X-Correlation-Id header and manages MDC context."""

    async def dispatch(self, request: Request, call_next) -> Response:
        raw_corr = request.headers.get("X-Correlation-Id")
        if raw_corr and VALID_CORRELATION_REGEX.match(raw_corr.strip()):
            correlation_id = raw_corr.strip()
        else:
            correlation_id = str(uuid.uuid4())

        token_corr = correlation_id_ctx.set(correlation_id)
        token_method = http_method_ctx.set(request.method)
        token_endpoint = api_endpoint_ctx.set(request.url.path)
        token_tenant = tenant_id_ctx.set(None)
        token_user = user_id_ctx.set(None)
        token_role = user_role_ctx.set(None)
        token_status = http_status_ctx.set(None)
        token_dur = duration_ms_ctx.set(None)

        start_time = time.time()
        try:
            response = await call_next(request)
            duration_ms = int((time.time() - start_time) * 1000)
            http_status_ctx.set(str(response.status_code))
            duration_ms_ctx.set(str(duration_ms))
            response.headers["X-Correlation-Id"] = correlation_id
            return response
        finally:
            correlation_id_ctx.reset(token_corr)
            http_method_ctx.reset(token_method)
            api_endpoint_ctx.reset(token_endpoint)
            tenant_id_ctx.reset(token_tenant)
            user_id_ctx.reset(token_user)
            user_role_ctx.reset(token_role)
            http_status_ctx.reset(token_status)
            duration_ms_ctx.reset(token_dur)


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncGenerator[None, None]:
    """Application lifespan manager: sets up logging and validates configuration."""
    settings = get_settings()
    configure_logging(settings.log_level)
    logger.info(
        "Starting Talent Hiring AI Service on %s:%s (env: %s)",
        settings.server_host,
        settings.server_port,
        settings.app_env,
    )
    # Validate that public key can be resolved
    try:
        settings.load_public_key()
        logger.info("JWT RSA Public Key loaded and validated successfully.")
    except Exception as exc:
        logger.warning(
            "JWT RSA Public Key could not be loaded at startup: %s. "
            "Ensure AUTH_JWT_PUBLIC_KEY is configured before serving authenticated endpoints.",
            exc,
        )
    yield
    logger.info("Stopping Talent Hiring AI Service.")


def create_application() -> FastAPI:
    """Factory function for FastAPI application initialization."""
    settings = get_settings()
    dev_endpoints = settings.development_endpoints_enabled()

    app = FastAPI(
        title="Talent Hiring AI Service",
        description="AI & Resume Intelligence Microservice for the Talent Hiring Platform",
        version="1.0.0",
        lifespan=lifespan,
        docs_url="/docs" if dev_endpoints else None,
        redoc_url="/redoc" if dev_endpoints else None,
        openapi_url="/openapi.json" if dev_endpoints else None,
    )

    # Middleware registration
    app.add_middleware(CorrelationIdMiddleware)
    # Wraps the routes (and CorrelationIdMiddleware): caps the body before the
    # application reads or parses it. CORS, when configured, is added after and
    # so wraps this one, which keeps CORS headers on a 413.
    app.add_middleware(RequestBodyLimitMiddleware)
    # Browsers reach this service only through the API Gateway, which serves the
    # SPA from the same origin, so no CORS is needed by default. A credentialed
    # wildcard origin is never allowed: origins must be listed explicitly.
    cors_origins = settings.cors_allowed_origin_list()
    if cors_origins:
        app.add_middleware(
            CORSMiddleware,
            allow_origins=cors_origins,
            allow_credentials=True,
            allow_methods=["GET", "POST"],
            allow_headers=["Content-Type", "Authorization", "X-Tenant-ID", "X-Correlation-Id", "X-XSRF-TOKEN"],
        )

    # Centralized exception handlers
    register_exception_handlers(app)

    # Routers
    app.include_router(health_router)
    app.include_router(resume_router)
    app.include_router(match_router)
    app.include_router(questions_router)
    app.include_router(market_salary_router)
    if dev_endpoints:
        app.include_router(auth_test_router)

    return app


app = create_application()

if __name__ == "__main__":
    current_settings = get_settings()
    uvicorn.run(
        "app.main:app",
        host=current_settings.server_host,
        port=current_settings.server_port,
        reload=current_settings.debug,
    )
