"""HTTP transport and authenticated CodeScene API client."""

from __future__ import annotations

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

RETRYABLE_STATUSES = {429, 500, 502, 503, 504}

class NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Do not forward the Authorization header to a redirect destination."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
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


class CodeSceneClient:
    def __init__(
        self,
        api_url: str,
        token: str,
        project_id: int,
        *,
        transport: Any = None,
        sleep: Callable[[float], None] = time.sleep,
        max_attempts: int = 4,
        request_timeout: float = 60,
        allow_insecure_http: bool = False,
    ) -> None:
        if not token:
            raise CodeSceneError("CODESCENE_TOKEN is required; do not put it in the repository")
        if project_id <= 0:
            raise CodeSceneError("CODESCENE_PROJECT_ID must be a positive integer")
        if max_attempts < 1:
            raise ValueError("max_attempts must be at least 1")

        self.api_url = normalize_api_url(api_url, allow_insecure_http=allow_insecure_http)
        self.token = token
        self.project_id = project_id
        self.project_path = f"/projects/{project_id}"
        self.transport = transport or UrllibTransport()
        self.sleep = sleep
        self.max_attempts = max_attempts
        self.request_timeout = request_timeout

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

        for attempt in range(self.max_attempts):
            try:
                raw = self.transport.send(
                    TransportRequest(
                        method=method,
                        url=url,
                        headers=headers,
                        timeout=self.request_timeout,
                    )
                )
            except (urllib.error.URLError, TimeoutError, OSError) as error:
                if attempt + 1 >= self.max_attempts:
                    raise CodeSceneError(f"{method} {path} failed: {error}") from error
                self.sleep(min(2**attempt, 10))
                continue

            if raw.status in RETRYABLE_STATUSES and attempt + 1 < self.max_attempts:
                self.sleep(self._retry_delay(raw, attempt))
                continue

            # Redact even a server-echoed token before data can reach an artifact.
            safe_body = raw.body.replace(self.token.encode("utf-8"), b"***")
            data = self._decode_body(safe_body)
            if raw.status not in expected:
                body = self._safe_error_body(safe_body)
                raise ApiError(method, path, raw.status, body)
            return ApiResponse(status=raw.status, data=data, raw_body=safe_body)

        raise AssertionError("retry loop exhausted unexpectedly")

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


def normalize_api_url(value: str, *, allow_insecure_http: bool = False) -> str:
    """Return an HTTPS API v2 base URL, accepting a server root as a shortcut."""

    value = (value or "").strip().rstrip("/")
    if not value:
        raise CodeSceneError(
            "CODESCENE_API_URL is required (for example https://api.codescene.io/v2 "
            "or https://codescene.example.com/api/v2)"
        )
    parsed = urllib.parse.urlsplit(value)
    if parsed.scheme not in {"https", "http"} or not parsed.netloc:
        raise CodeSceneError("CODESCENE_API_URL must be an absolute HTTP(S) URL")
    if parsed.scheme == "http" and not allow_insecure_http:
        raise CodeSceneError("HTTPS is required so the CodeScene token is not sent in clear text")
    if parsed.username or parsed.password:
        raise CodeSceneError("CODESCENE_API_URL must not contain credentials")
    if parsed.query or parsed.fragment:
        raise CodeSceneError("CODESCENE_API_URL must not contain a query or fragment")

    path = parsed.path.rstrip("/")
    if not path:
        path = "/v2" if parsed.hostname == "api.codescene.io" else "/api/v2"
    if not path.endswith("/v2"):
        raise CodeSceneError("CODESCENE_API_URL must end in /v2 or /api/v2")
    return urllib.parse.urlunsplit((parsed.scheme, parsed.netloc, path, "", ""))
