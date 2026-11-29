"""Authentication dependencies for RS256 JWT verification and tenant resolution."""
from __future__ import annotations

from typing import Annotated, Callable, Optional, Set

import jwt
from fastapi import Cookie, Depends, Header, Request

from app.config.settings import Settings, get_settings
from app.core.logging import get_logger, tenant_id_ctx, user_id_ctx, user_role_ctx
from app.exception.exceptions import AuthException, ForbiddenException
from app.model.auth_user import AuthenticatedUser

logger = get_logger(__name__)

ACCESS_COOKIE_NAME = "auth_access"
ALLOWED_ALGORITHMS = ["RS256", "RS384", "RS512"]


def extract_token_from_request(
    request: Request,
    auth_access: Optional[str] = Cookie(default=None, alias=ACCESS_COOKIE_NAME),
    authorization: Optional[str] = Header(default=None, alias="Authorization"),
) -> str:
    """Extracts raw JWT from HttpOnly cookie (primary) or Authorization Bearer header (fallback)."""
    # 1. Primary: HttpOnly auth_access cookie
    if auth_access and auth_access.strip():
        return auth_access.strip()

    # 2. Fallback: Authorization: Bearer <token>
    if authorization and authorization.strip():
        parts = authorization.strip().split()
        if len(parts) == 2 and parts[0].lower() == "bearer" and parts[1]:
            return parts[1]

    raise AuthException(message="Missing authentication token.")


def get_authenticated_user(
    request: Request,
    token: Annotated[str, Depends(extract_token_from_request)],
    settings: Annotated[Settings, Depends(get_settings)],
    x_tenant_id: Optional[str] = Header(default=None, alias="X-Tenant-ID"),
) -> AuthenticatedUser:
    """Validates RSA access token (RS256/RS384/RS512), extracts identity claims, and resolves tenant context."""
    try:
        public_key = settings.load_public_key()
    except Exception as exc:
        logger.error("Failed to load JWT public key: %s", exc)
        raise AuthException(message="Authentication service configuration error.") from exc

    try:
        payload = jwt.decode(
            token,
            public_key,
            algorithms=ALLOWED_ALGORITHMS,
            options={"require": ["exp", "sub"]},
        )
    except jwt.ExpiredSignatureError as exc:
        raise AuthException(message="Token has expired.") from exc
    except jwt.InvalidTokenError as exc:
        raise AuthException(message="Invalid authentication token.") from exc

    # 1. Validate token type is access
    token_type = payload.get("type")
    if token_type != "access":
        raise AuthException(message="Invalid token type.")

    # 2. Validate subject (user ID)
    subject = payload.get("sub")
    if subject is None:
        raise AuthException(message="Required JWT claims are missing.")
    try:
        user_id = int(subject)
    except (ValueError, TypeError) as exc:
        raise AuthException(message="Invalid user ID in JWT.") from exc

    # 3. Validate mandatory identity claims
    username = payload.get("username")
    user_type = payload.get("userType")
    tenant_id = payload.get("tenantId")

    if not username or not user_type or not tenant_id:
        raise AuthException(message="Required JWT claims are missing.")

    # 4. Extract permissions
    raw_permissions = payload.get("permissions")
    permissions: Set[str] = set()
    if isinstance(raw_permissions, (list, set, tuple)):
        for perm in raw_permissions:
            if perm and isinstance(perm, str) and perm.strip():
                permissions.add(perm.strip())

    # 5. Extract optional claims
    email = payload.get("email")
    candidate_id = payload.get("candidateId")
    if candidate_id is not None:
        try:
            candidate_id = int(candidate_id)
        except (ValueError, TypeError):
            candidate_id = None

    user = AuthenticatedUser(
        user_id=user_id,
        username=str(username).strip(),
        user_type=str(user_type).strip(),
        tenant_id=str(tenant_id).strip(),
        permissions=permissions,
        email=str(email).strip() if email else None,
        candidate_id=candidate_id,
    )

    # 6. Tenant isolation validation matching Java TenantResolver.resolveTenant:
    # If client passes X-Tenant-ID, it must match the authenticated JWT tenantId.
    if x_tenant_id and x_tenant_id.strip() and x_tenant_id.strip() != user.tenant_id:
        raise ForbiddenException(message="Tenant mismatch")

    tenant_id_ctx.set(user.tenant_id)
    user_id_ctx.set(str(user.user_id))
    user_role_ctx.set(user.user_type)
    return user


def require_any_permission(*permissions: str) -> Callable[[AuthenticatedUser], AuthenticatedUser]:
    """Dependency factory allowing a caller holding at least one of the permissions.

    Mirrors the legacy ``require_any_permission`` guards on the ``/ai`` router: an
    exact authority match, with no role-name bypass.
    """
    if not permissions:
        raise ValueError("require_any_permission needs at least one permission")

    def _any_permission_guard(
        user: Annotated[AuthenticatedUser, Depends(get_authenticated_user)],
    ) -> AuthenticatedUser:
        if not any(user.has_permission(p) for p in permissions):
            raise ForbiddenException(
                message=f"Missing required permission: one of {', '.join(permissions)}"
            )
        return user

    return _any_permission_guard


def require_permission(permission: str) -> Callable[[AuthenticatedUser], AuthenticatedUser]:
    """Dependency factory enforcing an explicit permission authority on an endpoint."""

    def _permission_guard(
        user: Annotated[AuthenticatedUser, Depends(get_authenticated_user)],
    ) -> AuthenticatedUser:
        if not user.has_permission(permission):
            raise ForbiddenException(message=f"Missing required permission: {permission}")
        return user

    return _permission_guard
