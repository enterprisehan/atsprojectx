"""Resume parsing and intelligence controller."""
from __future__ import annotations

import base64
import binascii
from typing import Annotated

from fastapi import APIRouter, Depends
from starlette.concurrency import run_in_threadpool

from app.api.dependencies.ai_access import parse_resume_access
from app.core.logging import get_logger
from app.dto.request.parse_resume_request import ParseResumeRequest
from app.dto.response.api_response import ApiResponse
from app.dto.response.parse_resume_response import ParseResumeResult
from app.exception.exceptions import ValidationException
from app.model.auth_user import AuthenticatedUser
from app.service import resume_parser as rp

logger = get_logger(__name__)

router = APIRouter(prefix="/api/v1/ai", tags=["ai"])

# Decoded résumé ceiling, shared with the parser (legacy utils/b64.py: 10 MB).
MAX_RESUME_BYTES = rp.MAX_RESUME_BYTES
# base64 is 4 characters per 3 bytes; reject an over-long string before decoding it.
_MAX_RESUME_B64_CHARS = (MAX_RESUME_BYTES * 4) // 3 + 4


def _decode_resume_base64(resume_b64: str) -> bytes:
    """Safely decodes base64-encoded resume data, validating format and size limits."""
    if not resume_b64 or not resume_b64.strip():
        raise ValidationException("Resume payload cannot be empty.")

    cleaned_b64 = resume_b64.strip()

    # Strip optional data URI prefix if provided (e.g. data:application/pdf;base64,...)
    if "," in cleaned_b64 and cleaned_b64.startswith("data:"):
        cleaned_b64 = cleaned_b64.split(",", 1)[1]

    if len(cleaned_b64) > _MAX_RESUME_B64_CHARS:
        raise ValidationException(
            f"Resume file exceeds maximum allowed size of {MAX_RESUME_BYTES // (1024 * 1024)} MB."
        )

    try:
        data = base64.b64decode(cleaned_b64, validate=True)
    except (binascii.Error, ValueError) as exc:
        raise ValidationException("Invalid resume data") from exc

    if not data:
        raise ValidationException("Decoded resume file is empty.")

    if len(data) > MAX_RESUME_BYTES:
        raise ValidationException(
            f"Resume file exceeds maximum allowed size of {MAX_RESUME_BYTES // (1024 * 1024)} MB."
        )

    return data


@router.post("/parse-resume", response_model=ApiResponse[ParseResumeResult])
async def parse_resume(
    payload: ParseResumeRequest,
    user: Annotated[AuthenticatedUser, Depends(parse_resume_access)],
) -> ApiResponse[ParseResumeResult]:
    """Extracts structured candidate profile data from an uploaded resume (PDF, DOCX, or TXT).

    Deterministic extraction preserves skill dictionaries, alias mappings, implied skills,
    experience date ranges, and internship vs. professional tenure separation.
    No personal info, resume text, or file bytes are logged.
    """
    data = _decode_resume_base64(payload.resume)

    # Execute CPU/IO-bound parsing in threadpool to keep the async event loop responsive
    result = await run_in_threadpool(rp.parse_resume_fields, data)

    if not result.get("ok"):
        error_msg = result.get("message", "Could not parse resume")
        logger.warning(
            "Resume parsing rejected for user_id=%s, tenant_id=%s: %s",
            user.user_id,
            user.tenant_id,
            error_msg,
        )
        raise ValidationException(error_msg)

    result.pop("ok", None)
    logger.info(
        "Resume parsed successfully for user_id=%s, tenant_id=%s (file_size=%d bytes)",
        user.user_id,
        user.tenant_id,
        len(data),
    )

    return ApiResponse.ok(
        data=ParseResumeResult(**result),
        message="Resume parsed successfully",
    )
