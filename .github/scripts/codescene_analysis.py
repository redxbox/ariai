"""Analysis discovery, scope verification, and bounded polling."""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import time
from typing import Any, Callable, NoReturn, cast

from codescene_client import CodeSceneClient
from codescene_common import (
    ApiResponse,
    CodeSceneError,
    Json,
    analysis_id_of,
    utc_now,
    write_json,
)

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


@dataclass(frozen=True)
class PollingOptions:
    """Time and sleeping boundaries for one bounded polling operation."""

    timeout_minutes: float
    poll_interval: float
    clock: Callable[[], float] = time.monotonic
    sleep: Callable[[float], None] = time.sleep


@dataclass(frozen=True)
class _PollingSnapshot:
    project: dict[str, Any]
    current_id: str | None
    status: str
    errors: Json
    is_new: bool


@dataclass(frozen=True)
class _ScopeAssessment:
    configured_value: Json
    detail: str
    user_confirmed: bool

    @property
    def verification(self) -> str:
        if self.configured_value is True:
            return "api-verified"
        if self.user_confirmed:
            return "user-confirmed"
        return "unverified"

    @property
    def detail_message(self) -> str:
        return self.detail or "The API did not expose scan-all-code-in-project"

    def as_dict(self) -> dict[str, Any]:
        result = {
            "verification": self.verification,
            "configured_value": self.configured_value,
            "full_code_health_scope_verified": self.configured_value is True,
        }
        if self.verification != "api-verified":
            result["detail"] = self.detail_message
        return result


def latest_analysis(client: CodeSceneClient) -> Json | None:
    response = client.request(
        "GET",
        client.project_path + "/analyses/latest",
        expected=(200, 404),
    )
    return None if response.status == 404 else response.data


def _configured_scope_value(payload: Json) -> Json:
    if not isinstance(payload, dict):
        return None
    config = payload.get("config")
    if not isinstance(config, dict):
        return None
    return config.get("scan-all-code-in-project")


def _read_scope(client: CodeSceneClient) -> tuple[Json, str]:
    endpoint = client.project_path + "/export/configuration/json"
    response = client.request("GET", endpoint, expected=(200, 403, 404))
    if response.status != 200:
        return None, f"Configuration endpoint returned HTTP {response.status}"
    return _configured_scope_value(response.data), ""


def _raise_scope_error(output_dir: Path, result: dict[str, Any], message: str) -> NoReturn:
    write_json(output_dir / "scope-preflight.json", result)
    raise CodeSceneError(message)


def verify_full_code_health_scope(
    client: CodeSceneClient,
    output_dir: Path,
    *,
    user_confirmed: bool,
) -> dict[str, Any]:
    """Ensure the project is configured to score all code, not only hotspots."""

    configured_value, detail = _read_scope(client)
    if configured_value is False:
        result = {
            "verification": "disabled",
            "configured_value": False,
            "full_code_health_scope_verified": False,
        }
        _raise_scope_error(
            output_dir,
            result,
            "Full Scan Code Health is disabled (scan-all-code-in-project=false); "
            "enable it in the CodeScene project before requesting a whole-project report",
        )

    assessment = _ScopeAssessment(configured_value, detail, user_confirmed)
    result = assessment.as_dict()
    if assessment.verification == "unverified":
        _raise_scope_error(
            output_dir,
            result,
            "Cannot verify Full Scan Code Health from the project configuration; "
            "enable it in CodeScene or explicitly confirm it when running the workflow",
        )
    write_json(output_dir / "scope-preflight.json", result)
    return result


def _polling_snapshot(
    client: CodeSceneClient,
    previous_analysis_id: str | None,
) -> _PollingSnapshot:
    project = client.request("GET", client.project_path).data
    if not isinstance(project, dict):
        raise CodeSceneError("Project details response must be a JSON object")
    latest = latest_analysis(client)
    current_id = analysis_id_of(latest)
    status = str(project.get("analysis_status") or "").strip().lower()
    errors = project.get("analysis_errors") or []
    is_new = current_id is not None and current_id != previous_analysis_id
    return _PollingSnapshot(project, current_id, status, errors, is_new)


def _record_polling_snapshot(
    output_dir: Path,
    previous_analysis_id: str | None,
    snapshot: _PollingSnapshot,
) -> None:
    write_json(
        output_dir / "polling-status.json",
        {
            "updated_at": utc_now(),
            "previous_analysis_id": previous_analysis_id,
            "latest_analysis_id": snapshot.current_id,
            "analysis_status": snapshot.status,
            "analysis_errors": snapshot.errors,
            "new_analysis_detected": snapshot.is_new,
        },
    )
    print(
        f"CodeScene status={snapshot.status or 'unknown'} "
        f"latest_analysis={snapshot.current_id or 'none'} new={str(snapshot.is_new).lower()}",
        flush=True,
    )


def _raise_analysis_failure(snapshot: _PollingSnapshot) -> None:
    if snapshot.status in FAILURE_ANALYSIS_STATUSES:
        raise CodeSceneError(
            f"CodeScene analysis {snapshot.current_id} failed with status '{snapshot.status}'"
        )
    if snapshot.errors:
        raise CodeSceneError(
            f"CodeScene analysis {snapshot.current_id} reported errors; see polling-status.json"
        )


def _terminal_analysis(snapshot: _PollingSnapshot) -> tuple[str, Json] | None:
    if not snapshot.is_new:
        return None
    _raise_analysis_failure(snapshot)
    if snapshot.status not in ACTIVE_ANALYSIS_STATUSES:
        return cast(str, snapshot.current_id), snapshot.project
    return None


def wait_for_new_analysis(
    client: CodeSceneClient,
    previous_analysis_id: str | None,
    output_dir: Path,
    **polling_options: Any,
) -> tuple[str, Json]:
    """Wait for a new terminal analysis using the original keyword contract."""

    options = polling_options.pop("options", None)
    if options is None:
        # The original public helper accepted these same fields as keywords.
        options = PollingOptions(**polling_options)
    elif polling_options:
        raise TypeError("Pass either options or polling keywords, not both")

    deadline = options.clock() + options.timeout_minutes * 60
    while True:
        snapshot = _polling_snapshot(client, previous_analysis_id)
        _record_polling_snapshot(output_dir, previous_analysis_id, snapshot)
        result = _terminal_analysis(snapshot)
        if result is not None:
            return result
        if options.clock() >= deadline:
            raise CodeSceneError(
                f"Timed out after {options.timeout_minutes:g} minutes waiting for a new completed analysis"
            )
        options.sleep(options.poll_interval)
