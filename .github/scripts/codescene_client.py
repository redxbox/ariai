"""HTTP transport and authenticated CodeScene API client."""

from __future__ import annotations

from dataclasses import dataclass, field
import json
import re
import time
from typing import Any, Callable
import urllib.error
import urllib.parse
import urllib.request

from codescene_common import (
    ApiError,
    ApiResponse,
    CodeSceneError,
    Json,
    TransportRequest,
    TransportResponse,
)
from codescene_url import normalize_api_url

RETRYABLE_STATUSES = {429, 500, 502, 503, 504}
IDEMPOTENT_METHODS = {"GET", "HEAD", "OPTIONS", "PUT", "DELETE"}


class NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Do not forward the Authorization header to a redirect destination."""

    def redirect_request(self, *_args):
        """Ignore all redirect metadata; urllib only needs the None result."""

        return None


class UrllibTransport:
    """Small injectable transport; HTTP errors are returned to the caller."""

    def __init__(self) -> None:
        self.opener = urllib.request.build_opener(NoRedirectHandler())

    def send(self, request: TransportRequest) -> TransportResponse:
        http_request = urllib.request.Request(
            request.url,
            headers=request.headers,
            method=request.method,
        )
        try:
            with self.opener.open(http_request, timeout=request.timeout) as response:
                return TransportResponse(
                    status=response.status,
                    body=response.read(),
                    headers=dict(response.headers.items()),
                )
        except urllib.error.HTTPError as error:
            return TransportResponse(
                status=error.code,
                body=error.read(),
                headers=dict(error.headers.items()) if error.headers else {},
            )


@dataclass(eq=False, repr=False)
class CodeSceneClient:
    """Authenticated client with injectable transport and retry policy."""

    api_url: str
    token: str
    project_id: int
    transport: Any = field(default=None, kw_only=True)
    sleep: Callable[[float], None] = field(default=time.sleep, kw_only=True)
    max_attempts: int = field(default=4, kw_only=True)
    request_timeout: float = field(default=60, kw_only=True)
    allow_insecure_http: bool = field(default=False, kw_only=True, repr=False)
    project_path: str = field(init=False)

    def __post_init__(self) -> None:
        if not self.token:
            raise CodeSceneError("CODESCENE_TOKEN is required; do not put it in the repository")
        if self.project_id <= 0:
            raise CodeSceneError("CODESCENE_PROJECT_ID must be a positive integer")
        if self.max_attempts < 1:
            raise ValueError("max_attempts must be at least 1")

        self.api_url = normalize_api_url(
            self.api_url,
            allow_insecure_http=self.allow_insecure_http,
        )
        self.project_path = f"/projects/{self.project_id}"
        self.transport = self.transport or UrllibTransport()

    def request(
        self,
        method: str,
        path: str,
        *,
        query: dict[str, Any] | None = None,
        expected: tuple[int, ...] = (200,),
    ) -> ApiResponse:
        if not path.startswith("/"):
            raise ValueError("API paths must start with '/'")
        request = self._transport_request(method, path, query)
        for attempt in range(self._attempts_for(method)):
            try:
                raw = self.transport.send(request)
            except (urllib.error.URLError, TimeoutError, OSError) as error:
                self._handle_transport_error(error, method, path, attempt)
                continue
            if self._should_retry(raw, method, attempt):
                self.sleep(self._retry_delay(raw, attempt))
                continue
            return self._api_response(raw, method, path, expected)
        raise AssertionError("retry loop exhausted unexpectedly")

    def _attempts_for(self, method: str) -> int:
        return self.max_attempts if method.upper() in IDEMPOTENT_METHODS else 1

    def _transport_request(
        self,
        method: str,
        path: str,
        query: dict[str, Any] | None,
    ) -> TransportRequest:
        url = self.api_url + path
        if query:
            url += "?" + urllib.parse.urlencode(query)
        headers = {
            "Accept": "application/json",
            "Authorization": f"Bearer {self.token}",
            "User-Agent": "ariai-codescene-full-scan/1.0",
        }
        if method == "POST":
            headers["Content-Type"] = "application/json"
        return TransportRequest(
            method=method,
            url=url,
            headers=headers,
            timeout=self.request_timeout,
        )

    def _handle_transport_error(
        self,
        error: OSError,
        method: str,
        path: str,
        attempt: int,
    ) -> None:
        if attempt + 1 >= self._attempts_for(method):
            raise CodeSceneError(f"{method} {path} failed: {error}") from error
        self.sleep(min(2**attempt, 10))

    def _should_retry(self, response: TransportResponse, method: str, attempt: int) -> bool:
        if method.upper() not in IDEMPOTENT_METHODS:
            return False
        return response.status in RETRYABLE_STATUSES and attempt + 1 < self.max_attempts

    def _api_response(
        self,
        raw: TransportResponse,
        method: str,
        path: str,
        expected: tuple[int, ...],
    ) -> ApiResponse:
        # Redact even a server-echoed token before data can reach an artifact.
        safe_body = raw.body.replace(self.token.encode("utf-8"), b"***")
        data = self._decode_body(safe_body)
        if raw.status not in expected:
            body = self._safe_error_body(safe_body)
            raise ApiError(method, path, raw.status, body)
        return ApiResponse(status=raw.status, data=data, raw_body=safe_body)

    @staticmethod
    def _retry_delay(response: TransportResponse, attempt: int) -> float:
        retry_after = response.headers.get("Retry-After", "")
        if retry_after.isdigit():
            return min(float(retry_after), 60.0)
        return float(min(2**attempt, 10))

    @staticmethod
    def _decode_body(body: bytes) -> Json:
        if not body:
            return None
        text = body.decode("utf-8", errors="replace")
        try:
            return json.loads(text)
        except json.JSONDecodeError:
            return text

    def _safe_error_body(self, body: bytes) -> str:
        text = body.decode("utf-8", errors="replace")
        text = text.replace(self.token, "***")
        return re.sub(r"\s+", " ", text).strip()[:1000]
