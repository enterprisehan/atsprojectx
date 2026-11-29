"""Standard success response envelope matching Java ApiResponse<T>."""
from __future__ import annotations

from typing import Generic, Optional, TypeVar

from pydantic import BaseModel

T = TypeVar("T")


class ApiResponse(BaseModel, Generic[T]):
    """Standard success response envelope: { status: 'success', message: '...', data: ... }."""

    status: str = "success"
    message: Optional[str] = None
    data: Optional[T] = None

    @classmethod
    def ok(cls, data: Optional[T] = None, message: Optional[str] = None) -> ApiResponse[T]:
        return cls(status="success", message=message, data=data)
