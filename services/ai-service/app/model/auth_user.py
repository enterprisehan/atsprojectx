"""Domain model for the authenticated principal, matching Java AuthenticatedUser."""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Optional, Set


@dataclass(frozen=True)
class AuthenticatedUser:
    """Authenticated user principal extracted from verified RS256 JWT."""

    user_id: int
    username: str
    user_type: str
    tenant_id: str
    permissions: Set[str] = field(default_factory=set)
    email: Optional[str] = None
    candidate_id: Optional[int] = None

    def has_permission(self, permission: str) -> bool:
        """Checks if the user holds the specified permission authority."""
        return permission in self.permissions

    def is_candidate(self) -> bool:
        """Returns True if the principal is a candidate portal user."""
        return self.user_type.upper() == "CANDIDATE"

    def is_admin(self) -> bool:
        """Returns True if the principal has administrative authority."""
        return self.user_type.upper() in {"ADMIN", "MANAGEMENT", "SUPER_ADMIN"}
