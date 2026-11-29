"""AI Market Salary Benchmark controller."""
from __future__ import annotations

from typing import Annotated, Optional

from fastapi import APIRouter, Depends, Header
from starlette.concurrency import run_in_threadpool

from app.api.dependencies.ai_access import market_salary_access
from app.api.dependencies.services import get_market_salary_service
from app.core.logging import get_logger
from app.dto.request.market_salary_request import MarketSalaryRequest
from app.dto.response.api_response import ApiResponse
from app.dto.response.market_salary_response import MarketSalaryResult
from app.exception.exceptions import ValidationException
from app.model.auth_user import AuthenticatedUser
from app.service.market_salary_service import MarketSalaryService

logger = get_logger(__name__)

router = APIRouter(prefix="/api/v1/ai", tags=["ai"])


@router.post("/market-salary", response_model=ApiResponse[MarketSalaryResult])
async def market_salary(
    payload: MarketSalaryRequest,
    user: Annotated[AuthenticatedUser, Depends(market_salary_access)],
    market_salary_service: Annotated[MarketSalaryService, Depends(get_market_salary_service)],
    x_correlation_id: Optional[str] = Header(default=None, alias="X-Correlation-Id"),
) -> ApiResponse[MarketSalaryResult]:
    """Provides AI market-salary benchmark estimates and skill demand insights.

    - Accepts role, skills, experience, location, candidate current CTC, and currency.
    - If Gemini is unconfigured or unavailable, returns diagnostic explanation with available=False.
    - If Gemini output cannot be parsed or is empty, returns diagnostic explanation with available=True.
    - On success, returns minimum, median, and maximum absolute CTC with demand and insight.
    - Never logs personal candidate identity details.
    """
    clean_role = payload.role.strip() if payload.role else ""
    if not clean_role:
        raise ValidationException("Role cannot be empty.")

    currency = (payload.currency or "INR").strip().upper() or "INR"

    result = await run_in_threadpool(
        market_salary_service.estimate_market_salary,
        role=clean_role,
        skills=payload.skills,
        experience=payload.experience,
        location=payload.location,
        current_ctc=payload.current_ctc,
        currency=currency,
    )

    logger.info(
        "Market salary estimate completed for user_id=%s, correlation_id=%s, role='%s', available=%s",
        user.user_id,
        x_correlation_id,
        clean_role,
        result.get("available"),
    )

    return ApiResponse.ok(
        data=MarketSalaryResult(**result),
        message=result.get("message"),
    )
