"""Per-caller sliding-window rate limit for the AI endpoints.

The legacy ``/ai`` router allowed 20 requests per 60 s per (client IP, path).
Behind the API Gateway every request arrives from the gateway's address, so an
IP key would put all users in one bucket. This limiter keys on the verified JWT
identity instead: (tenant, user, path).

State is in-process and bounded. With more than one worker or replica the limit
applies per process, not globally.
"""
# No "from __future__ import annotations": FastAPI must evaluate the
# Annotated[..., Depends(guard)] below eagerly, because ``guard`` is a closure
# variable it could not resolve from a string annotation.
import math
import threading
import time
from collections import OrderedDict, deque
from typing import Annotated, Callable, Deque, Optional

from fastapi import Depends, Request

from app.config.settings import Settings, get_settings
from app.exception.exceptions import RateLimitException
from app.model.auth_user import AuthenticatedUser

_MAX_BUCKETS = 50_000


class SlidingWindowRateLimiter:
    """Thread-safe sliding-window counter with a bounded LRU of buckets."""

    def __init__(self, max_buckets: int = _MAX_BUCKETS, clock: Callable[[], float] = time.monotonic) -> None:
        self._buckets: "OrderedDict[str, Deque[float]]" = OrderedDict()
        self._max_buckets = max_buckets
        self._clock = clock
        self._lock = threading.Lock()

    def try_acquire(self, key: str, limit: int, window_seconds: int) -> Optional[int]:
        """Records a hit. Returns None if allowed, else seconds until a slot frees."""
        now = self._clock()
        cutoff = now - window_seconds
        with self._lock:
            bucket = self._buckets.get(key)
            if bucket is None:
                bucket = deque()
                self._buckets[key] = bucket
            else:
                self._buckets.move_to_end(key)
            while bucket and bucket[0] <= cutoff:
                bucket.popleft()
            if len(bucket) >= limit:
                return max(1, math.ceil(bucket[0] + window_seconds - now))
            bucket.append(now)
            while len(self._buckets) > self._max_buckets:
                self._buckets.popitem(last=False)
            return None

    def reset(self) -> None:
        with self._lock:
            self._buckets.clear()


_limiter = SlidingWindowRateLimiter()


def get_rate_limiter() -> SlidingWindowRateLimiter:
    return _limiter


def rate_limited(
    guard: Callable[..., AuthenticatedUser],
) -> Callable[..., AuthenticatedUser]:
    """Wraps an auth/permission dependency so the budget is charged only to
    callers that passed it (unauthenticated or forbidden calls are not counted)."""

    def _rate_limited_guard(
        request: Request,
        user: Annotated[AuthenticatedUser, Depends(guard)],
        settings: Annotated[Settings, Depends(get_settings)],
        limiter: Annotated[SlidingWindowRateLimiter, Depends(get_rate_limiter)],
    ) -> AuthenticatedUser:
        key = f"ai:{user.tenant_id}:{user.user_id}:{request.url.path}"
        retry_after = limiter.try_acquire(
            key,
            settings.ai_rate_limit_requests,
            settings.ai_rate_limit_window_seconds,
        )
        if retry_after is not None:
            raise RateLimitException(retry_after_seconds=retry_after)
        return user

    return _rate_limited_guard
