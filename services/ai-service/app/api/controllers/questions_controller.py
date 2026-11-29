"""AI Interview Question generation controller."""
from __future__ import annotations

import base64
import binascii
from typing import Annotated, Optional

from fastapi import APIRouter, Depends, Header
from starlette.concurrency import run_in_threadpool

from app.api.dependencies.ai_access import questions_access
from app.api.dependencies.services import get_question_service
from app.core.logging import get_logger
from app.dto.request.questions_request import DEFAULT_RECRUITER_PROMPT, QuestionsRequest
from app.dto.response.api_response import ApiResponse
from app.dto.response.questions_response import QuestionsResult
from app.exception.exceptions import ValidationException
from app.model.auth_user import AuthenticatedUser
from app.service import resume_parser as rp
from app.service.question_service import QuestionService

logger = get_logger(__name__)

router = APIRouter(prefix="/api/v1/ai", tags=["ai"])

# Decoded résumé ceiling, shared with the parser (legacy utils/b64.py: 10 MB).
MAX_RESUME_BYTES = rp.MAX_RESUME_BYTES
_MAX_RESUME_B64_CHARS = (MAX_RESUME_BYTES * 4) // 3 + 4


def _decode_resume_base64(resume_b64: str) -> bytes:
    """Safely decodes base64-encoded resume data, validating format and size limits."""
    if resume_b64 is None:
        raise ValidationException("Invalid resume data")

    cleaned_b64 = resume_b64.strip()
    if not cleaned_b64:
        # Empty string decodes to empty bytes (handled as no text found)
        return b""

    # Strip optional data URI prefix if provided (e.g. data:application/pdf;base64,...)
    if "," in cleaned_b64 and cleaned_b64.startswith("data:"):
        cleaned_b64 = cleaned_b64.split(",", 1)[1]

    if len(cleaned_b64) > _MAX_RESUME_B64_CHARS:
        raise ValidationException(
            f"Resume payload exceeds maximum permitted size of {MAX_RESUME_BYTES // (1024 * 1024)} MB."
        )

    try:
        data = base64.b64decode(cleaned_b64, validate=True)
    except (binascii.Error, ValueError) as exc:
        raise ValidationException("Invalid resume data") from exc

    if len(data) > MAX_RESUME_BYTES:
        raise ValidationException(
            f"Resume payload exceeds maximum permitted size of {MAX_RESUME_BYTES // (1024 * 1024)} MB."
        )

    return data


@router.post("/questions", response_model=ApiResponse[QuestionsResult])
async def generate_questions(
    payload: QuestionsRequest,
    user: Annotated[AuthenticatedUser, Depends(questions_access)],
    question_service: Annotated[QuestionService, Depends(get_question_service)],
    x_correlation_id: Optional[str] = Header(default=None, alias="X-Correlation-Id"),
) -> ApiResponse[QuestionsResult]:
    """Generates technical interview questions from a candidate's resume and recruiter prompt.

    - Decodes base64 resume and extracts text via deterministic parser.
    - If no text found or AI is not configured, returns diagnostic message with available=False/True.
    - If Gemini is configured, invokes prompt generation in threadpool and structures markdown/JSON.
    - Never logs candidate resume text, personal details, or prompt contents.
    """
    data = _decode_resume_base64(payload.resume)
    prompt = (payload.recruiter_prompt or "").strip() or DEFAULT_RECRUITER_PROMPT

    result = await run_in_threadpool(
        question_service.generate_questions,
        data,
        prompt,
    )

    logger.info(
        "Question generation completed for user_id=%s, correlation_id=%s, available=%s, sections_count=%d",
        user.user_id,
        x_correlation_id,
        result.get("available"),
        len(result.get("sections", [])),
    )

    return ApiResponse.ok(
        data=QuestionsResult(**result),
        message=result.get("message"),
    )
