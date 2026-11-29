"""Structured JSON logging configuration with sensitive data sanitization and MDC-equivalent context."""
from __future__ import annotations

import contextvars
from datetime import datetime, timedelta, timezone
import json
import logging
import re
import sys
from typing import Any

# Context variables for request-bound diagnostic metadata
correlation_id_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar("correlation_id", default=None)
tenant_id_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar("tenant_id", default=None)
user_id_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar("user_id", default=None)
user_role_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar("user_role", default=None)
http_method_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar("http_method", default=None)
api_endpoint_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar("api_endpoint", default=None)
http_status_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar("http_status", default=None)
duration_ms_ctx: contextvars.ContextVar[str | None] = contextvars.ContextVar("duration_ms", default=None)

# Regex patterns to sanitize from logs
_BEARER_PATTERN = re.compile(r"Bearer\s+([A-Za-z0-9\-_=]+\.[A-Za-z0-9\-_=]+\.?[A-Za-z0-9\-_.+/=]*)", re.IGNORECASE)
_JWT_PATTERN = re.compile(r"eyJ[A-Za-z0-9\-_=]+\.eyJ[A-Za-z0-9\-_=]+\.[A-Za-z0-9\-_.+/=]*")
_KEY_PATTERN = re.compile(r"-----BEGIN[A-Z\s]+KEY-----[\s\S]*?-----END[A-Z\s]+KEY-----")

KOLKATA_TZ = timezone(timedelta(hours=5, minutes=30))


class SensitiveDataSanitizingFilter(logging.Filter):
    """Filter that scrubs JWTs, private keys, and sensitive tokens from log records."""

    def filter(self, record: logging.LogRecord) -> bool:
        if isinstance(record.msg, str):
            record.msg = self._sanitize(record.msg)
        if record.args:
            if isinstance(record.args, dict):
                record.args = {k: self._sanitize_value(v) for k, v in record.args.items()}
            elif isinstance(record.args, tuple):
                record.args = tuple(self._sanitize_value(v) for v in record.args)
        return True

    @classmethod
    def _sanitize(cls, text: str) -> str:
        text = _BEARER_PATTERN.sub("Bearer [REDACTED_TOKEN]", text)
        text = _JWT_PATTERN.sub("[REDACTED_JWT]", text)
        text = _KEY_PATTERN.sub("[REDACTED_KEY_MATERIAL]", text)
        return text

    @classmethod
    def _sanitize_value(cls, val: Any) -> Any:
        if isinstance(val, str):
            return cls._sanitize(val)
        return val


class StructuredJsonFormatter(logging.Formatter):
    """Formats log records as single-line JSON adhering to the standardized application schema."""

    def format(self, record: logging.LogRecord) -> str:
        dt = datetime.fromtimestamp(record.created, tz=KOLKATA_TZ)
        ts_str = dt.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3]
        offset = dt.strftime("%z")
        if len(offset) == 5:
            ts_str += offset[:3] + ":" + offset[3:]
        else:
            ts_str += "+05:30"

        msg = record.getMessage()
        msg = SensitiveDataSanitizingFilter._sanitize(msg)

        data: dict[str, Any] = {
            "timestamp": ts_str,
            "service": "ai-service",
            "serviceName": "ai-service",
            "level": record.levelname,
            "loggerName": record.name,
            "threadName": record.threadName,
            "message": msg,
        }

        # Context fields
        cid = getattr(record, "correlationId", None) or correlation_id_ctx.get()
        if cid:
            data["correlationId"] = str(cid)

        tid = getattr(record, "tenantId", None) or tenant_id_ctx.get()
        if tid:
            data["tenantId"] = str(tid)

        uid = getattr(record, "userId", None) or user_id_ctx.get()
        if uid:
            data["userId"] = str(uid)

        urole = getattr(record, "userRole", None) or user_role_ctx.get()
        if urole:
            data["userRole"] = str(urole)

        method = getattr(record, "httpMethod", None) or http_method_ctx.get()
        if method:
            data["httpMethod"] = str(method)

        endpoint = getattr(record, "apiEndpoint", None) or api_endpoint_ctx.get()
        if endpoint:
            data["apiEndpoint"] = str(endpoint)

        status = getattr(record, "httpStatus", None) or http_status_ctx.get()
        if status:
            data["httpStatus"] = str(status)

        dur = getattr(record, "executionDurationMs", None) or duration_ms_ctx.get()
        if dur:
            data["executionDurationMs"] = str(dur)

        if record.exc_info:
            data["stackTrace"] = self.formatException(record.exc_info)

        return json.dumps(data)


def configure_logging(log_level: str = "INFO") -> None:
    """Configures application-wide structured JSON logging with sensitive data sanitization."""
    root_logger = logging.getLogger()
    root_logger.setLevel(log_level.upper())

    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(StructuredJsonFormatter())
    handler.addFilter(SensitiveDataSanitizingFilter())

    root_logger.handlers = [handler]


def get_logger(name: str) -> logging.Logger:
    """Returns a module logger configured with the sanitizing filter."""
    logger = logging.getLogger(name)
    logger.addFilter(SensitiveDataSanitizingFilter())
    return logger
