#!/usr/bin/env python3
"""Run and export a full CodeScene analysis through the REST API v2.

The access token is read only from CODESCENE_TOKEN. The output directory contains
raw JSON for every successful endpoint, a human-readable summary, and a manifest
that explicitly lists unavailable endpoints. No project configuration or PM
integration credentials are exported.
"""

from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import dataclass
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import sys
import time
from typing import Any, Callable
import urllib.error
import urllib.parse
import urllib.request


Json = Any
RETRYABLE_STATUSES = {429, 500, 502, 503, 504}
ACTIVE_ANALYSIS_STATUSES = {
    "",
    "analyzing",
    "in_progress",
    "in-progress",
    "pending",
    "queued",
    "running",
    "scheduled",
    "starting",
    "unknown",
}
FAILURE_ANALYSIS_STATUSES = {
    "canceled",
    "cancelled",
    "error",
    "failed",
    "failure",
    "timeout",
}


class CodeSceneError(RuntimeError):
    """An expected, safely reportable CodeScene error."""


class ApiError(CodeSceneError):
    """A non-successful HTTP response from CodeScene."""

    def __init__(self, method: str, path: str, status: int, body: str) -> None:
        self.method = method
        self.path = path
        self.status = status
        self.body = body
        detail = f": {body}" if body else ""
        super().__init__(f"{method} {path} returned HTTP {status}{detail}")


@dataclass(frozen=True)
class TransportRequest:
    method: str
    url: str
    headers: dict[str, str]
    timeout: float


@dataclass(frozen=True)
class TransportResponse:
    status: int
    body: bytes
    headers: dict[str, str]


@dataclass(frozen=True)
class ApiResponse:
    status: int
    data: Json
    raw_body: bytes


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


def utc_now() -> str:
    return datetime.now(timezone.utc).isoformat()


def write_json(path: Path, data: Json) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(data, ensure_ascii=False, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )


def analysis_id_of(analysis: Json) -> str | None:
    if not isinstance(analysis, dict) or analysis.get("id") is None:
        return None
    return str(analysis["id"])


def latest_analysis(client: CodeSceneClient) -> Json | None:
    response = client.request(
        "GET",
        client.project_path + "/analyses/latest",
        expected=(200, 404),
    )
    return None if response.status == 404 else response.data


def verify_full_code_health_scope(
    client: CodeSceneClient,
    output_dir: Path,
    *,
    user_confirmed: bool,
) -> dict[str, Any]:
    """Ensure the project is configured to score all code, not only hotspots."""

    endpoint = client.project_path + "/export/configuration/json"
    response = client.request("GET", endpoint, expected=(200, 403, 404))
    configured_value: Json = None
    detail = ""
    if response.status == 200:
        payload = response.data
        config = payload.get("config") if isinstance(payload, dict) else None
        configured_value = config.get("scan-all-code-in-project") if isinstance(config, dict) else None
    else:
        detail = f"Configuration endpoint returned HTTP {response.status}"

    if configured_value is False:
        result = {
            "verification": "disabled",
            "configured_value": False,
            "full_code_health_scope_verified": False,
        }
        write_json(output_dir / "scope-preflight.json", result)
        raise CodeSceneError(
            "Full Scan Code Health is disabled (scan-all-code-in-project=false); "
            "enable it in the CodeScene project before requesting a whole-project report"
        )

    if configured_value is True:
        result = {
            "verification": "api-verified",
            "configured_value": True,
            "full_code_health_scope_verified": True,
        }
    elif user_confirmed:
        result = {
            "verification": "user-confirmed",
            "configured_value": configured_value,
            "full_code_health_scope_verified": False,
            "detail": detail or "The API did not expose scan-all-code-in-project",
        }
    else:
        result = {
            "verification": "unverified",
            "configured_value": configured_value,
            "full_code_health_scope_verified": False,
            "detail": detail or "The API did not expose scan-all-code-in-project",
        }
        write_json(output_dir / "scope-preflight.json", result)
        raise CodeSceneError(
            "Cannot verify Full Scan Code Health from the project configuration; "
            "enable it in CodeScene or explicitly confirm it when running the workflow"
        )

    write_json(output_dir / "scope-preflight.json", result)
    return result


def wait_for_new_analysis(
    client: CodeSceneClient,
    previous_analysis_id: str | None,
    output_dir: Path,
    *,
    timeout_minutes: float,
    poll_interval: float,
    clock: Callable[[], float] = time.monotonic,
    sleep: Callable[[float], None] = time.sleep,
) -> tuple[str, Json]:
    """Wait until both a new analysis ID and a terminal project status exist."""

    deadline = clock() + timeout_minutes * 60
    while True:
        project = client.request("GET", client.project_path).data
        if not isinstance(project, dict):
            raise CodeSceneError("Project details response must be a JSON object")
        latest = latest_analysis(client)
        current_id = analysis_id_of(latest)
        status = str(project.get("analysis_status") or "").strip().lower()
        errors = project.get("analysis_errors") or []
        is_new = current_id is not None and current_id != previous_analysis_id

        write_json(
            output_dir / "polling-status.json",
            {
                "updated_at": utc_now(),
                "previous_analysis_id": previous_analysis_id,
                "latest_analysis_id": current_id,
                "analysis_status": status,
                "analysis_errors": errors,
                "new_analysis_detected": is_new,
            },
        )
        print(
            f"CodeScene status={status or 'unknown'} "
            f"latest_analysis={current_id or 'none'} new={str(is_new).lower()}",
            flush=True,
        )

        if is_new and status in FAILURE_ANALYSIS_STATUSES:
            raise CodeSceneError(f"CodeScene analysis {current_id} failed with status '{status}'")
        if is_new and errors:
            raise CodeSceneError(
                f"CodeScene analysis {current_id} reported errors; see polling-status.json"
            )
        if is_new and status not in ACTIVE_ANALYSIS_STATUSES:
            return current_id, project

        if clock() >= deadline:
            raise CodeSceneError(
                f"Timed out after {timeout_minutes:g} minutes waiting for a new completed analysis"
            )
        sleep(poll_interval)


class _PagedExportState:
    """Mutable state for one bounded paginated export."""

    def __init__(
        self,
        client: CodeSceneClient,
        endpoint: str,
        key: str,
        query: dict[str, Any] | None,
        pagination: dict[str, Any],
    ) -> None:
        self.client = client
        self.endpoint = endpoint
        self.key = key
        self.query = query
        self.pagination = pagination
        self.items: list[Json] = []
        self.first_page: dict[str, Any] = {}
        self.page = 1
        self.max_pages = 1

    def collect(self) -> None:
        while True:
            data = self._request_page()
            self._accept_page(data)
            if self.page >= self.max_pages:
                break
            self._require_nonempty_page(data)
            self._advance_page()

    def _request_page(self) -> dict[str, Any]:
        # Copy the original query for every request; in particular,
        # refactoring_targets=true must also be sent on page 2+.
        page_query = dict(self.query or {})
        page_query["page"] = self.page
        response = self.client.request("GET", self.endpoint, query=page_query)
        data = response.data
        if not isinstance(data, dict) or not isinstance(data.get(self.key), list):
            raise CodeSceneError(
                f"{self.endpoint} page {self.page} did not return an object containing a '{self.key}' array"
            )
        return data

    def _accept_page(self, data: dict[str, Any]) -> None:
        self._validate_page_number(data)
        if self.page == 1:
            self.first_page = data
        self.items.extend(data[self.key])
        self.pagination["record_count"] = len(self.items)
        self._update_max_pages(data)
        self.pagination.update(
            {
                "exported_page_count": self.page,
                "max_pages": self.max_pages,
            }
        )
        print(f"Exported {self.endpoint} page {self.page}/{self.max_pages}", flush=True)

    def _validate_page_number(self, data: dict[str, Any]) -> None:
        if data.get("page") is None:
            return
        try:
            returned_page = int(data["page"])
        except (TypeError, ValueError) as error:
            raise CodeSceneError(
                f"{self.endpoint} page {self.page} returned an invalid page value"
            ) from error
        if returned_page != self.page:
            raise CodeSceneError(
                f"{self.endpoint} returned page {returned_page} when page {self.page} was requested"
            )

    def _update_max_pages(self, data: dict[str, Any]) -> None:
        try:
            # Retain the largest advertised page count. A later page
            # must not be able to shorten an already-known export.
            reported_max_pages = max(1, int(data.get("max_pages", self.max_pages)))
            self.max_pages = max(self.max_pages, reported_max_pages)
        except (TypeError, ValueError) as error:
            raise CodeSceneError(
                f"{self.endpoint} page {self.page} returned an invalid max_pages value"
            ) from error

    def _require_nonempty_page(self, data: dict[str, Any]) -> None:
        if not data[self.key]:
            raise CodeSceneError(
                f"{self.endpoint} returned an empty page {self.page} before max_pages={self.max_pages}"
            )

    def _advance_page(self) -> None:
        self.page += 1
        if self.page > 10000:
            raise CodeSceneError(f"{self.endpoint} exceeded the 10000-page safety limit")


class AnalysisExporter:
    def __init__(
        self,
        client: CodeSceneClient,
        output_dir: Path,
        *,
        analysis_id: str,
        previous_analysis_id: str | None,
        triggered: bool,
        project: Json,
        started_at: str,
        scope_preflight: Json = None,
    ) -> None:
        self.client = client
        self.output_dir = output_dir
        self.analysis_id = analysis_id
        self.previous_analysis_id = previous_analysis_id
        self.triggered = triggered
        self.project = project
        self.started_at = started_at
        self.scope_preflight = scope_preflight
        self.analysis_path = f"{client.project_path}/analyses/{analysis_id}"
        self.unavailable: list[dict[str, Any]] = []
        self.counts: dict[str, int] = {}
        self.component_index: list[dict[str, Any]] = []
        # Keyed by output path so endpoints sharing a result key (notably
        # technical-debt) cannot overwrite each other's counts or page state.
        self.pagination: dict[str, dict[str, Any]] = {}

    @property
    def incomplete_paginated_exports(self) -> list[dict[str, Any]]:
        return [
            item
            for item in self.pagination.values()
            if not item.get("complete", False)
            or item.get("exported_page_count") != item.get("max_pages")
        ]

    @property
    def api_export_complete(self) -> bool:
        return not self.unavailable and not self.incomplete_paginated_exports

    def _record_unavailable(self, endpoint: str, error: CodeSceneError) -> None:
        item: dict[str, Any] = {"endpoint": endpoint}
        if isinstance(error, ApiError):
            item["http_status"] = error.status
        else:
            item["error_type"] = type(error).__name__
        self.unavailable.append(item)
        print(f"::warning::Export unavailable for {endpoint}: {error}", flush=True)

    def export_optional(self, endpoint: str, relative_output: str) -> Json | None:
        try:
            response = self.client.request("GET", endpoint)
        except CodeSceneError as error:
            self._record_unavailable(endpoint, error)
            return None
        write_json(self.output_dir / relative_output, response.data)
        if isinstance(response.data, list):
            count_key = Path(relative_output).with_suffix("").as_posix()
            self.counts[count_key] = len(response.data)
        return response.data

    def export_paged(
        self,
        endpoint: str,
        key: str,
        relative_output: str,
        *,
        query: dict[str, Any] | None = None,
        required: bool = False,
    ) -> Json | None:
        output_path = Path(relative_output).as_posix()
        pagination: dict[str, Any] = {
            "endpoint": endpoint,
            "output": output_path,
            "result_key": key,
            "exported_page_count": 0,
            "max_pages": None,
            "record_count": 0,
            "complete": False,
        }
        self.pagination[output_path] = pagination
        state = _PagedExportState(self.client, endpoint, key, query, pagination)
        try:
            state.collect()
        except CodeSceneError as error:
            # Keep the partial page state even when no partial JSON file is
            # written. The manifest must never describe this as complete.
            pagination["complete"] = False
            if required:
                raise
            error_endpoint = endpoint
            if query:
                error_endpoint += "?" + urllib.parse.urlencode(query)
            self._record_unavailable(error_endpoint, error)
            return None
        return self._write_paged_export(state, relative_output, output_path)

    def _write_paged_export(
        self,
        state: _PagedExportState,
        relative_output: str,
        output_path: str,
    ) -> Json:
        combined = {
            key_name: value
            for key_name, value in state.first_page.items()
            if key_name not in {"page", "max_pages", state.key}
        }
        combined.update(
            {
                "page": 1,
                "max_pages": state.max_pages,
                "exported_page_count": state.page,
                state.key: state.items,
            }
        )
        write_json(self.output_dir / relative_output, combined)
        # Use the output path rather than the API result key. Both technical-
        # debt endpoints return `result`, but need independent count entries;
        # retaining nested directories also keeps component outputs distinct.
        count_key = Path(relative_output).with_suffix("").as_posix()
        self.counts[count_key] = len(state.items)
        # Normally the loop ends at page == max_pages. Keep the equality
        # check explicit so inconsistent API metadata cannot be called complete.
        state.pagination["complete"] = state.page == state.max_pages
        return combined

    def run(self) -> tuple[Json, Json | None]:
        analysis = self._read_analysis()
        files = self.export_paged(
            self.analysis_path + "/files",
            "files",
            "files.json",
            query={"page_size": 200, "order_by": "change_frequency"},
            required=True,
        )
        components = self._export_core_collections()
        self._export_optional_endpoints()
        self._export_component_details(components)
        self._write_project_status()
        return analysis, files

    def _read_analysis(self) -> Json:
        analysis_response = self.client.request("GET", self.analysis_path)
        analysis = analysis_response.data
        if analysis_id_of(analysis) != self.analysis_id:
            raise CodeSceneError("CodeScene returned a different analysis ID than requested")
        write_json(self.output_dir / "analysis.json", analysis)
        return analysis

    def _export_core_collections(self) -> Json | None:
        components = self.export_paged(
            self.analysis_path + "/components",
            "components",
            "components.json",
        )
        self.export_paged(
            self.analysis_path + "/commits",
            "commits",
            "commits.json",
            query={"page_size": 200},
        )
        self.export_paged(
            self.analysis_path + "/issues",
            "issues",
            "issues.json",
            query={"page_size": 200},
        )
        return components

    def _export_optional_endpoints(self) -> None:
        # The fourth tuple item is the paginated result key. Technical-debt
        # uses `result` for both variants; treating it as a one-off optional
        # endpoint silently saved only page 1.
        optional_endpoints = [
            (self.analysis_path + "/commit-activity", "commit-activity.json", None, None),
            (self.analysis_path + "/author-statistics", "author-statistics.json", None, None),
            (self.analysis_path + "/branch-statistics", "branch-statistics.json", None, None),
            (self.analysis_path + "/technical-debt", "technical-debt.json", None, "result"),
            (
                self.analysis_path + "/technical-debt",
                "technical-debt-refactoring-targets.json",
                {"refactoring_targets": "true"},
                "result",
            ),
            (self.analysis_path + "/experience/languages", "experience-languages.json", None, None),
            (self.client.project_path + "/repositories", "repositories.json", None, None),
            ("/metadata/code-health-rules", "code-health-rules.json", None, None),
            ("/version", "version.json", None, None),
        ]
        for endpoint, output, query, result_key in optional_endpoints:
            self._export_optional_endpoint(endpoint, output, query, result_key)

    def _export_optional_endpoint(
        self,
        endpoint: str,
        output: str,
        query: dict[str, Any] | None,
        result_key: str | None,
    ) -> None:
        if result_key is not None:
            self.export_paged(endpoint, result_key, output, query=query)
        elif query:
            try:
                response = self.client.request("GET", endpoint, query=query)
                write_json(self.output_dir / output, response.data)
            except CodeSceneError as error:
                self._record_unavailable(endpoint + "?" + urllib.parse.urlencode(query), error)
        else:
            self.export_optional(endpoint, output)

    def _export_component_details(self, components: Json | None) -> None:
        if components:
            self._export_components(components.get("components", []))

    def _write_project_status(self) -> None:
        safe_project = {
            key: self.project.get(key)
            for key in ("id", "name", "analysis_status", "analysis_errors")
            if key in self.project
        }
        write_json(self.output_dir / "project-status.json", safe_project)

    def _export_components(self, components: list[Json]) -> None:
        for index, component in enumerate(components, start=1):
            self._export_component(index, component)
        write_json(self.output_dir / "component-details-index.json", self.component_index)

    def _export_component(self, index: int, component: Json) -> None:
        if not isinstance(component, dict):
            self._record_unavailable(
                f"{self.analysis_path}/components[{index}]",
                CodeSceneError("Component entry is not an object"),
            )
            return
        name, ref, candidates = self._component_identity(index, component)
        details_endpoint, details, last_error = self._find_component_details(candidates)
        entry, prefix = self._component_entry(index, name, ref)
        if details_endpoint is None or details is None:
            entry["status"] = "unavailable"
            self.component_index.append(entry)
            self._record_unavailable(
                f"{self.analysis_path}/components/{name}",
                last_error or CodeSceneError("Component details unavailable"),
            )
            return
        self._export_available_component(entry, prefix, details_endpoint, details)

    def _component_identity(self, index: int, component: dict[str, Any]) -> tuple[str, str, list[str]]:
        name = str(component.get("name") or f"component-{index}")
        ref = str(component.get("ref") or "")
        candidates = [name]
        ref_name = urllib.parse.unquote(ref.rstrip("/").rsplit("/", 1)[-1])
        if ref_name and ref_name not in candidates:
            candidates.append(ref_name)
        return name, ref, candidates

    def _find_component_details(
        self,
        candidates: list[str],
    ) -> tuple[str | None, Json | None, CodeSceneError | None]:
        details_endpoint = None
        details = None
        last_error: CodeSceneError | None = None
        for candidate in candidates:
            endpoint = (
                f"{self.analysis_path}/components/"
                + urllib.parse.quote(candidate, safe="")
            )
            try:
                details = self.client.request("GET", endpoint).data
                details_endpoint = endpoint
                break
            except ApiError as error:
                last_error = error
                if error.status != 404:
                    break
            except CodeSceneError as error:
                last_error = error
                break
        return details_endpoint, details, last_error

    def _component_entry(self, index: int, name: str, ref: str) -> tuple[dict[str, Any], str]:
        slug = re.sub(r"[^A-Za-z0-9._-]+", "-", name).strip(".-")[:60]
        slug = slug or "component"
        prefix = f"{index:04d}-{slug}"
        return {"name": name, "ref": ref}, prefix

    def _export_available_component(
        self,
        entry: dict[str, Any],
        prefix: str,
        details_endpoint: str,
        details: Json,
    ) -> None:
        details_output = f"components/details/{prefix}.json"
        write_json(self.output_dir / details_output, details)
        entry["details_file"] = details_output
        files_output = f"components/files/{prefix}.json"
        component_files = self.export_paged(
            details_endpoint + "/files",
            "files",
            files_output,
            query={"page_size": 200, "order_by": "change_frequency"},
        )
        if component_files is not None:
            entry["files_file"] = files_output
            entry["file_count"] = len(component_files.get("files", []))
        experience_output = f"components/experience/{prefix}.json"
        experience = self.export_optional(
            details_endpoint + "/experience/languages",
            experience_output,
        )
        if experience is not None:
            entry["experience_file"] = experience_output
        entry["status"] = "exported"
        self.component_index.append(entry)

    def write_report(self, analysis: Json, files: Json | None) -> None:
        report = build_markdown_report(
            analysis=analysis,
            files=files,
            counts=self.counts,
            unavailable=self.unavailable,
            component_index=self.component_index,
            scope_preflight=self.scope_preflight,
            pagination=self.pagination,
        )
        (self.output_dir / "report.md").write_text(report, encoding="utf-8")

    def write_manifest(self) -> None:
        files: list[dict[str, Any]] = []
        incomplete_exports = self.incomplete_paginated_exports
        for path in sorted(self.output_dir.rglob("*")):
            if not path.is_file() or path.name == "export-manifest.json":
                continue
            content = path.read_bytes()
            files.append(
                {
                    "path": path.relative_to(self.output_dir).as_posix(),
                    "bytes": len(content),
                    "sha256": hashlib.sha256(content).hexdigest(),
                }
            )
        write_json(
            self.output_dir / "export-manifest.json",
            {
                "schema_version": 1,
                "project_id": self.client.project_id,
                "analysis_id": self.analysis_id,
                "previous_analysis_id": self.previous_analysis_id,
                "triggered_new_analysis": self.triggered,
                "analysis_status": self.project.get("analysis_status"),
                "full_code_health_scope": self.scope_preflight,
                "started_at": self.started_at,
                "completed_at": utc_now(),
                "api_export_complete": self.api_export_complete,
                "pagination_complete": not incomplete_exports,
                "unavailable_endpoints": self.unavailable,
                "pagination": self.pagination,
                "incomplete_exports": incomplete_exports,
                "counts": self.counts,
                "notes": [
                    "All pages of successful paginated endpoints are combined without dropping item fields.",
                    "pagination records output-specific page counts, record counts, and completion state.",
                    "Project configuration and PM integration credentials are intentionally not exported.",
                    "api_export_complete is false for unavailable endpoints or incomplete paginated exports.",
                    "Artifacts can contain author names, issue data, repository paths, and internal analysis paths.",
                ],
                "files": files,
            },
        )


def _report_header(
    analysis: Json,
    scope_preflight: Json,
    unavailable: list[dict[str, Any]],
    incomplete_pagination: list[dict[str, Any]],
) -> list[str]:
    lines = [
        f"# CodeScene full analysis: {analysis.get('name') or analysis.get('id')}",
        "",
        f"- **Analysis ID:** `{analysis.get('id')}`",
        f"- **Project ID:** `{analysis.get('project_id')}`",
        f"- **Analysis time:** {analysis.get('readable_analysis_time') or 'not supplied'}",
        "- **Scope:** full project analysis, not a pull-request delta analysis",
        "",
        "> This Markdown file is a summary. The JSON files contain every field returned by",
        "> each successful API endpoint. See `export-manifest.json` for coverage and hashes.",
        "",
    ]
    if isinstance(scope_preflight, dict):
        verification = scope_preflight.get("verification")
        scope_labels = {
            "api-verified": "verified for all code via project configuration",
            "user-confirmed": "confirmed manually; API verification was unavailable",
            "disabled": "disabled",
            "unverified": "not verified",
        }
        lines.extend(
            [
                f"- **Full Code Health Scan:** {scope_labels.get(verification, markdown_text(verification))}",
                "",
            ]
        )
        if verification == "user-confirmed":
            lines.extend(
                [
                    "> **Scope warning:** the API could not verify that every file was scored;",
                    "> the user explicitly confirmed the Full Scan Code Health setting.",
                    "",
                ]
            )

    if unavailable or incomplete_pagination:
        lines.extend(
            [
                "> **Warning:** one or more API endpoints or pages were unavailable or incomplete.",
                "> This is a partial API export, not a complete one; see `export-manifest.json`",
                "> and the pagination table below for details.",
                "",
            ]
        )
    return lines


def _report_metrics(analysis: Json) -> list[str]:
    metrics = analysis.get("high_level_metrics") or {}
    lines = ["## High-level metrics", "", "| Metric | Value |", "|---|---:|"]
    metric_labels = {
        "code_health_weighted_average_current": "Average Code Health",
        "hotspots_code_health_now_weighted_average": "Hotspot Code Health",
        "code_health_now_worst_performer": "Worst performer",
        "system_mastery": "System mastery",
        "lines_of_code": "Lines of code",
        "active_developers": "Active developers",
    }
    for key, label in metric_labels.items():
        if key in metrics:
            lines.append(f"| {label} | {markdown_value(metrics[key])} |")
    coverage = analysis.get("code_coverage") or {}
    for key, label in (("overall_coverage", "Overall coverage"), ("hotspot_coverage", "Hotspot coverage")):
        if key in coverage:
            lines.append(f"| {label} | {markdown_value(coverage[key])} |")
    return lines


def _report_counts(counts: dict[str, int], summary: Json) -> list[str]:
    lines = ["", "## Exported record counts", "", "| Record | Count |", "|---|---:|"]
    for key in (
        "files",
        "components",
        "commits",
        "issues",
        "author-statistics",
        "branch-statistics",
        "technical-debt",
        "technical-debt-refactoring-targets",
    ):
        if key in counts:
            lines.append(f"| {key} | {counts[key]} |")
    for key in ("commits", "entities", "change_entities", "authors_count", "active_authors_count"):
        if key in summary:
            lines.append(f"| Analysis summary: {key} | {markdown_value(summary[key])} |")
    return lines


def _report_pagination(pagination: dict[str, dict[str, Any]]) -> list[str]:
    if not pagination:
        return []
    lines = [
        "",
        "## Paginated exports",
        "",
        "| Output | Pages exported | Max pages | Records | Status |",
        "|---|---:|---:|---:|---|",
    ]
    for output, item in sorted(pagination.items()):
        complete = item.get("complete", False) and item.get("exported_page_count") == item.get("max_pages")
        status = "complete" if complete else "INCOMPLETE"
        lines.append(
            f"| `{markdown_text(output)}` "
            f"| {markdown_value(item.get('exported_page_count'))} "
            f"| {markdown_value(item.get('max_pages'))} "
            f"| {markdown_value(item.get('record_count'))} "
            f"| {status} |"
        )
    return lines


def _report_revisions(analysis: Json) -> list[str]:
    revisions = analysis.get("analysis_repo_revisions") or []
    if not revisions:
        return []
    lines = ["", "## Analyzed revisions", "", "| Repository | Revision |", "|---|---|"]
    for revision in revisions:
        if isinstance(revision, dict):
            lines.append(
                f"| {markdown_text(revision.get('repo'))} | `{markdown_text(revision.get('revision'))}` |"
            )
    return lines


def _report_file_summary(analysis: Json) -> list[str]:
    file_summary = analysis.get("file_summary") or []
    if not file_summary:
        return []
    lines = [
        "",
        "## Files by language",
        "",
        "| Language | Files | Code | Blank | Comment |",
        "|---|---:|---:|---:|---:|",
    ]
    for item in file_summary:
        if isinstance(item, dict):
            lines.append(
                "| "
                + " | ".join(
                    markdown_value(item.get(key))
                    for key in ("language", "number_of_files", "code", "blank", "comment")
                )
                + " |"
            )
    return lines


def _file_health_score(item: Json) -> float | None:
    if not isinstance(item, dict):
        return None
    health = item.get("code_health") or {}
    return numeric(health.get("current_score")) if isinstance(health, dict) else None


def _report_file_health(files: Json | None) -> list[str]:
    file_items = files.get("files", []) if isinstance(files, dict) else []
    scored_files = [item for item in file_items if _file_health_score(item) is not None]
    scored_files.sort(
        key=lambda item: (
            _file_health_score(item),
            -numeric(item.get("change_frequency")) if numeric(item.get("change_frequency")) is not None else 0,
        )
    )
    if not scored_files:
        return []
    lines = [
        "",
        "## Lowest current Code Health scores (up to 25)",
        "",
        "| File | Health | LOC | Defects | Change frequency |",
        "|---|---:|---:|---:|---:|",
    ]
    for item in scored_files[:25]:
        health = item.get("code_health") or {}
        lines.append(
            f"| `{markdown_text(item.get('path') or item.get('name'))}` "
            f"| {markdown_value(health.get('current_score'))} "
            f"| {markdown_value(item.get('lines_of_code'))} "
            f"| {markdown_value(item.get('number_of_defects'))} "
            f"| {markdown_value(item.get('change_frequency'))} |"
        )
    return lines


def _report_violations(files: Json | None) -> list[str]:
    file_items = files.get("files", []) if isinstance(files, dict) else []
    violations: Counter[str] = Counter()
    for item in file_items:
        if not isinstance(item, dict):
            continue
        for violation in item.get("code_health_rule_violations") or []:
            if not isinstance(violation, dict):
                continue
            name = str(violation.get("code_smell") or "Unknown")
            try:
                amount = int(violation.get("count", 1))
            except (TypeError, ValueError):
                amount = 1
            violations[name] += amount
    if not violations:
        return []
    lines = ["", "## Code Health rule violations", "", "| Rule | Count |", "|---|---:|"]
    for name, count in violations.most_common(30):
        lines.append(f"| {markdown_text(name)} | {count} |")
    return lines


def _report_components(component_index: list[dict[str, Any]]) -> list[str]:
    if not component_index:
        return []
    lines = [
        "",
        "## Architectural components",
        "",
        "| Component | Status | Files |",
        "|---|---|---:|",
    ]
    for component in component_index:
        lines.append(
            f"| {markdown_text(component.get('name'))} "
            f"| {markdown_text(component.get('status'))} "
            f"| {markdown_value(component.get('file_count'))} |"
        )
    return lines


def _report_unavailable(unavailable: list[dict[str, Any]]) -> list[str]:
    if not unavailable:
        return []
    lines = ["", "## Unavailable endpoints", ""]
    for item in unavailable:
        status = item.get("http_status") or item.get("error_type") or "error"
        lines.append(f"- `{markdown_text(item.get('endpoint'))}` — {markdown_text(status)}")
    return lines


def _report_footer() -> list[str]:
    return [
        "",
        "## Full data",
        "",
        "Start with `analysis.json`, `files.json`, `components.json`, and the other JSON files.",
        "`export-manifest.json` lists every artifact file, its SHA-256 hash, record counts,",
        "and any endpoint that could not be exported. No access token is written to this artifact.",
        "",
    ]


def build_markdown_report(
    *,
    analysis: Json,
    files: Json | None,
    counts: dict[str, int],
    unavailable: list[dict[str, Any]],
    component_index: list[dict[str, Any]],
    scope_preflight: Json = None,
    pagination: dict[str, dict[str, Any]] | None = None,
) -> str:
    """Build a concise index; the JSON files remain the authoritative full export."""
    analysis = analysis if isinstance(analysis, dict) else {}
    pagination = pagination or {}
    incomplete_pagination = [
        item
        for item in pagination.values()
        if not item.get("complete", False)
        or item.get("exported_page_count") != item.get("max_pages")
    ]
    sections = (
        _report_header(analysis, scope_preflight, unavailable, incomplete_pagination),
        _report_metrics(analysis),
        _report_counts(counts, analysis.get("summary") or {}),
        _report_pagination(pagination),
        _report_revisions(analysis),
        _report_file_summary(analysis),
        _report_file_health(files),
        _report_violations(files),
        _report_components(component_index),
        _report_unavailable(unavailable),
        _report_footer(),
    )
    return "\n".join(line for section in sections for line in section)

def numeric(value: Json) -> float | None:
    if isinstance(value, bool) or value is None:
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def markdown_text(value: Json) -> str:
    if value is None:
        return "—"
    return str(value).replace("|", "\\|").replace("\r", " ").replace("\n", " ")


def markdown_value(value: Json) -> str:
    if value is None or value == "-" or value == "":
        return "—"
    return markdown_text(value)


def write_artifact_readme(output_dir: Path) -> None:
    (output_dir / "README.txt").write_text(
        "CodeScene full-scan artifact\n"
        "===========================\n\n"
        "1. Read report.md for the summary and direct links to the main datasets.\n"
        "2. Read export-manifest.json to verify endpoint coverage, counts, and SHA-256 hashes.\n"
        "3. Use the JSON files for the complete data returned by each successful endpoint.\n"
        "4. polling-status.json and project-status.json describe the completed analysis state.\n\n"
        "If api_export_complete is false, unavailable_endpoints and incomplete_exports list what is missing.\n"
        "pagination records each output's exported pages, maximum pages, records, and completion state.\n"
        "Project configuration and PM integration credentials are not exported.\n"
        "The access token is not exported. Treat the artifact as sensitive: it can contain\n"
        "author names, issue data, repository paths, and internal CodeScene analysis paths.\n",
        encoding="utf-8",
    )


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="Empty output directory")
    parser.add_argument(
        "--trigger",
        action=argparse.BooleanOptionalAction,
        default=True,
        help="Trigger a new analysis; use --no-trigger to export the latest completed one",
    )
    parser.add_argument(
        "--confirm-full-code-health",
        action="store_true",
        help="Confirm Full Scan Code Health when the API cannot read the project setting",
    )
    parser.add_argument("--timeout-minutes", type=float, default=60)
    parser.add_argument("--poll-interval", type=float, default=15)
    parser.add_argument(
        "--allow-insecure-http",
        action="store_true",
        help="Allow cleartext HTTP only for a deliberate local test (never use in CI)",
    )
    args = parser.parse_args(argv)
    if args.timeout_minutes <= 0 or args.poll_interval <= 0:
        parser.error("timeout and poll interval must be positive")
    return args


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    output_dir: Path = args.output
    if output_dir.exists() and any(output_dir.iterdir()):
        raise CodeSceneError(f"Output directory is not empty: {output_dir}")
    output_dir.mkdir(parents=True, exist_ok=True)
    started_at = utc_now()

    project_id_text = os.environ.get("CODESCENE_PROJECT_ID", "")
    try:
        project_id = int(project_id_text)
    except ValueError as error:
        raise CodeSceneError("CODESCENE_PROJECT_ID must be a positive integer") from error
    client = CodeSceneClient(
        os.environ.get("CODESCENE_API_URL", ""),
        os.environ.get("CODESCENE_TOKEN", ""),
        project_id,
        allow_insecure_http=args.allow_insecure_http,
    )

    scope_preflight = verify_full_code_health_scope(
        client,
        output_dir,
        user_confirmed=args.confirm_full_code_health,
    )
    previous = latest_analysis(client)
    previous_id = analysis_id_of(previous)
    trigger_response: ApiResponse | None = None
    if args.trigger:
        trigger_response = client.request(
            "POST",
            client.project_path + "/run-analysis",
            expected=(200, 201, 202, 204),
        )
        if trigger_response.raw_body:
            suffix = ".json" if isinstance(trigger_response.data, (dict, list)) else ".txt"
            (output_dir / ("trigger-response" + suffix)).write_bytes(trigger_response.raw_body)
        analysis_id, project = wait_for_new_analysis(
            client,
            previous_id,
            output_dir,
            timeout_minutes=args.timeout_minutes,
            poll_interval=args.poll_interval,
        )
    else:
        if previous is None or previous_id is None:
            raise CodeSceneError("No completed analysis exists to export")
        analysis_id = previous_id
        project = client.request("GET", client.project_path).data

    exporter = AnalysisExporter(
        client,
        output_dir,
        analysis_id=analysis_id,
        previous_analysis_id=previous_id,
        triggered=args.trigger,
        project=project,
        started_at=started_at,
        scope_preflight=scope_preflight,
    )
    analysis, files = exporter.run()
    exporter.write_report(analysis, files)
    write_artifact_readme(output_dir)
    exporter.write_manifest()
    print(
        f"CodeScene analysis {analysis_id} exported to {output_dir} "
        f"(api_export_complete={str(exporter.api_export_complete).lower()})",
        flush=True,
    )
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except CodeSceneError as error:
        print(f"::error::{error}", file=sys.stderr)
        sys.exit(1)
