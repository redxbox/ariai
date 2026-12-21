"""Validation and normalization for CodeScene API base URLs."""

from __future__ import annotations

import urllib.parse

from codescene_common import CodeSceneError


def normalize_api_url(value: str, *, allow_insecure_http: bool = False) -> str:
    """Return an HTTPS API v2 base URL, accepting a server root as a shortcut."""

    parsed = _parse_api_url(value, allow_insecure_http=allow_insecure_http)
    path = _versioned_path(parsed)
    return urllib.parse.urlunsplit((parsed.scheme, parsed.netloc, path, "", ""))


def _parse_api_url(value: str, *, allow_insecure_http: bool) -> urllib.parse.SplitResult:
    value = (value or "").strip().rstrip("/")
    if not value:
        raise CodeSceneError(
            "CODESCENE_API_URL is required (for example https://api.codescene.io/v2 "
            "or https://codescene.example.com/api/v2)"
        )
    parsed = urllib.parse.urlsplit(value)
    _validate_scheme(parsed)
    _validate_transport(parsed, allow_insecure_http=allow_insecure_http)
    _validate_credentials(parsed)
    _validate_query_or_fragment(parsed)
    return parsed


def _validate_scheme(parsed: urllib.parse.SplitResult) -> None:
    if parsed.scheme not in {"https", "http"} or not parsed.netloc:
        raise CodeSceneError("CODESCENE_API_URL must be an absolute HTTP(S) URL")


def _validate_transport(
    parsed: urllib.parse.SplitResult,
    *,
    allow_insecure_http: bool,
) -> None:
    if parsed.scheme == "http" and not allow_insecure_http:
        raise CodeSceneError("HTTPS is required so the CodeScene token is not sent in clear text")


def _validate_credentials(parsed: urllib.parse.SplitResult) -> None:
    if parsed.username or parsed.password:
        raise CodeSceneError("CODESCENE_API_URL must not contain credentials")


def _validate_query_or_fragment(parsed: urllib.parse.SplitResult) -> None:
    if parsed.query or parsed.fragment:
        raise CodeSceneError("CODESCENE_API_URL must not contain a query or fragment")


def _versioned_path(parsed: urllib.parse.SplitResult) -> str:
    path = parsed.path.rstrip("/")
    if not path:
        path = _default_path(parsed)
    if not path.endswith("/v2"):
        raise CodeSceneError("CODESCENE_API_URL must end in /v2 or /api/v2")
    return path


def _default_path(parsed: urllib.parse.SplitResult) -> str:
    if parsed.hostname == "api.codescene.io":
        return "/v2"
    return "/api/v2"
