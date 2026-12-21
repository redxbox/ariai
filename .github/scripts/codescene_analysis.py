"""Analysis discovery, scope verification, and bounded polling."""

from __future__ import annotations

from pathlib import Path
import time
from typing import Any, Callable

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
