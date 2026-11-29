"""Resume to job matching controllers — single match and batch screening."""
from __future__ import annotations

from typing import Annotated, Optional

from fastapi import APIRouter, Depends, Header
from starlette.concurrency import run_in_threadpool

from app.api.controllers.resume_controller import _decode_resume_base64
from app.api.dependencies.ai_access import match_access
from app.api.dependencies.auth import extract_token_from_request
from app.api.dependencies.services import (
    get_candidate_client,
    get_job_client,
    get_matching_service,
)
from app.client.candidate_client import CandidateClient
from app.client.job_client import JobClient
from app.core.logging import get_logger
from app.dto.request.match_batch_request import MatchBatchRequest
from app.dto.request.match_request import MatchRequest
from app.dto.response.api_response import ApiResponse
from app.dto.response.batch_match_response import (
    BatchCandidateResult,
    BatchJobSummary,
    BatchMatchResult,
    BatchSkippedCandidate,
)
from app.dto.response.match_response import MatchResult
from app.exception.exceptions import ValidationException
from app.model.auth_user import AuthenticatedUser
from app.service.matching_service import MatchingService

logger = get_logger(__name__)

router = APIRouter(prefix="/api/v1/ai", tags=["ai"])


@router.post("/match", response_model=ApiResponse[MatchResult])
async def match_resume(
    payload: MatchRequest,
    user: Annotated[AuthenticatedUser, Depends(match_access)],
    token: Annotated[str, Depends(extract_token_from_request)],
    job_client: Annotated[JobClient, Depends(get_job_client)],
    matching_service: Annotated[MatchingService, Depends(get_matching_service)],
    x_correlation_id: Optional[str] = Header(default=None, alias="X-Correlation-Id"),
) -> ApiResponse[MatchResult]:
    """Matches a single candidate resume against a job requisition.

    - Resolves requisition details from Job Service via job_client using caller's JWT & tenant context.
    - Decodes resume and matches required skills, calculating exact, synonym, and implied matches.
    - When Gemini is configured, expands missing skills to check for prerequisite branches.
    - Computes skill fit (60%) and experience fit (40%) to produce overall match percentage.
    - Raw resume content, candidate contact details, and JWT tokens are never logged.
    """
    data = _decode_resume_base64(payload.resume)

    # Fetch job requisition details from Job Service
    job = await job_client.get_job(
        job_id=str(payload.job_id),
        token=token,
        tenant_id=user.tenant_id,
        correlation_id=x_correlation_id,
    )

    # Execute CPU/IO-bound parsing and scoring in threadpool
    result = await run_in_threadpool(
        matching_service.match_resume_to_job,
        data,
        job.skills,
        job.experience_min,
        job.experience_max,
        payload.candidate_experience,
    )

    if result.get("error"):
        error_msg = result["error"]
        logger.warning(
            "Matching failed for job_id=%s, user_id=%s: %s",
            job.id,
            user.user_id,
            error_msg,
        )
        raise ValidationException(error_msg)

    # Attach requisition metadata to match result
    result["client"] = job.client
    result["role"] = job.role

    logger.info(
        "Resume matched successfully against job_id=%s for user_id=%s (overall=%s%%, ai_used=%s)",
        job.id,
        user.user_id,
        result.get("overall_match_percentage"),
        result.get("ai_used"),
    )

    return ApiResponse.ok(data=MatchResult(**result))


@router.post("/match-batch", response_model=ApiResponse[BatchMatchResult])
async def match_batch(
    payload: MatchBatchRequest,
    user: Annotated[AuthenticatedUser, Depends(match_access)],
    token: Annotated[str, Depends(extract_token_from_request)],
    job_client: Annotated[JobClient, Depends(get_job_client)],
    candidate_client: Annotated[CandidateClient, Depends(get_candidate_client)],
    matching_service: Annotated[MatchingService, Depends(get_matching_service)],
    x_correlation_id: Optional[str] = Header(default=None, alias="X-Correlation-Id"),
) -> ApiResponse[BatchMatchResult]:
    """Score candidates already in the ATS database against one requirement, ranked.

    - Resolves requisition details once from Job Service.
    - Deduplicates candidate IDs preserving their original requested sequence.
    - Sequentially fetches each candidate's profile and resume bytes from Candidate Service.
    - Candidates without a resume on file are recorded in 'skipped' (reason: "No résumé on file").
    - Resumes that fail text extraction are recorded in 'skipped' with the extraction error.
    - Successful evaluations are enriched with ATS candidate row details and sorted descending by overall_match_percentage.
    - Sequential processing ensures sub-skill Gemini cache warms candidate 1 and is reused by candidates 2..N.
    """
    # 1. Fetch target job requisition once
    job = await job_client.get_job(
        job_id=str(payload.job_id),
        token=token,
        tenant_id=user.tenant_id,
        correlation_id=x_correlation_id,
    )

    results: list[dict] = []
    skipped: list[dict] = []

    # 2. Deduplicate candidate IDs preserving order
    deduped_cids = list(dict.fromkeys(payload.candidate_ids))

    # 3. Process candidates sequentially
    for cid in deduped_cids:
        candidate = await candidate_client.get_candidate_with_resume(
            candidate_id=cid,
            token=token,
            tenant_id=user.tenant_id,
            correlation_id=x_correlation_id,
        )

        res, skip = await run_in_threadpool(
            matching_service.match_candidate_record,
            candidate_id=cid,
            candidate_name=candidate.name,
            candidate_email=candidate.email,
            candidate_status=candidate.status,
            candidate_recruiter=candidate.recruiter or candidate.management,
            candidate_experience=candidate.experience,
            resume_bytes=candidate.resume_bytes,
            job_skills=job.skills,
            experience_min=job.experience_min,
            experience_max=job.experience_max,
        )

        if skip:
            skipped.append(skip)
        elif res:
            results.append(res)

    # 4. Sort results descending by overall_match_percentage (legacy behavior)
    results.sort(key=lambda r: r.get("overall_match_percentage") or 0.0, reverse=True)

    batch_result = BatchMatchResult(
        job=BatchJobSummary(
            id=job.id,
            role=job.role,
            client=job.client,
            location=job.location,
            skills=job.skills,
            experience_min=job.experience_min,
            experience_max=job.experience_max,
        ),
        results=[BatchCandidateResult(**r) for r in results],
        skipped=[BatchSkippedCandidate(**s) for s in skipped],
        ai_used=matching_service.gemini_client.available,
    )

    logger.info(
        "Batch match completed for job_id=%s, total_candidates=%d, scored=%d, skipped=%d, ai_used=%s",
        job.id,
        len(deduped_cids),
        len(results),
        len(skipped),
        batch_result.ai_used,
    )

    return ApiResponse.ok(data=batch_result)
