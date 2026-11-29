"""Authentication verification controller (used for security verification and test suite)."""
from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends

from app.api.dependencies.auth import get_authenticated_user, require_permission
from app.dto.response.api_response import ApiResponse
from app.model.auth_user import AuthenticatedUser

router = APIRouter(prefix="/api/v1/auth-test", tags=["auth-test"])


@router.get("/me", response_model=ApiResponse[dict])
def get_current_user_profile(
    user: Annotated[AuthenticatedUser, Depends(get_authenticated_user)],
) -> ApiResponse[dict]:
    """Returns the authenticated principal details extracted from RS256 JWT."""
    return ApiResponse.ok(
        data={
            "user_id": user.user_id,
            "username": user.username,
            "user_type": user.user_type,
            "tenant_id": user.tenant_id,
            "permissions": sorted(list(user.permissions)),
            "email": user.email,
            "candidate_id": user.candidate_id,
        },
        message="Authenticated successfully",
    )


@router.get("/guarded", response_model=ApiResponse[dict])
def guarded_endpoint(
    user: Annotated[AuthenticatedUser, Depends(require_permission("candidate.create"))],
) -> ApiResponse[dict]:
    """Protected endpoint requiring explicit 'candidate.create' permission."""
    return ApiResponse.ok(
        data={"access": "granted", "username": user.username},
        message="Permission verified",
    )
