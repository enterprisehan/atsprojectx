"""Request-body size cap, applied before FastAPI reads or parses the body.

FastAPI parses the JSON body before dependencies (authentication, permissions,
rate limit) run, so without a cap an unauthenticated caller could make the
service buffer and parse an arbitrarily large body. The API Gateway caps bodies
at 25 MB; this keeps the service's own bound at what a 10 MB résumé needs
(base64 plus JSON overhead), including for callers that bypass the gateway.
"""
from __future__ import annotations

from starlette.types import ASGIApp, Message, Receive, Scope, Send

from app.dto.response.error_response import ApiErrorResponse
from app.service import resume_parser as rp

# base64 of the largest accepted résumé, plus headroom for the other JSON fields.
MAX_REQUEST_BODY_BYTES = (rp.MAX_RESUME_BYTES * 4) // 3 + 4 + 64 * 1024

_MESSAGE = "Request body is too large."


class RequestBodyLimitMiddleware:
    """Rejects bodies over ``max_bytes`` with 413 before the application sees them.

    With a Content-Length the declared size decides (the server enforces the
    framing). Without one (chunked), the body is read here up to the limit and
    then replayed to the application, which would buffer it anyway.
    """

    def __init__(self, app: ASGIApp, max_bytes: int = MAX_REQUEST_BODY_BYTES) -> None:
        self.app = app
        self.max_bytes = max_bytes

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        declared = _content_length(scope)
        if declared is not None and declared > self.max_bytes:
            await _reject(scope, send)
            return

        if declared is not None:
            await self.app(scope, receive, send)
            return

        chunks: list[bytes] = []
        received = 0
        while True:
            message = await receive()
            if message["type"] != "http.request":
                # Client went away before finishing the body; nothing to serve.
                return
            chunk = message.get("body", b"")
            received += len(chunk)
            if received > self.max_bytes:
                await _reject(scope, send)
                return
            chunks.append(chunk)
            if not message.get("more_body", False):
                break

        replayed = False

        async def replay_receive() -> Message:
            nonlocal replayed
            if not replayed:
                replayed = True
                return {"type": "http.request", "body": b"".join(chunks), "more_body": False}
            return await receive()

        await self.app(scope, replay_receive, send)


def _content_length(scope: Scope) -> int | None:
    for name, value in scope.get("headers", []):
        if name == b"content-length":
            try:
                return int(value)
            except ValueError:
                return None
    return None


async def _reject(scope: Scope, send: Send) -> None:
    body = ApiErrorResponse(
        status=413, error="PAYLOAD_TOO_LARGE", message=_MESSAGE, path=scope.get("path", ""), details=[],
    ).model_dump_json().encode("utf-8")
    await send({
        "type": "http.response.start",
        "status": 413,
        "headers": [(b"content-type", b"application/json"), (b"content-length", str(len(body)).encode())],
    })
    await send({"type": "http.response.body", "body": body})
