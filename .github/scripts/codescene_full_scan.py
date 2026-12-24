#!/usr/bin/env python3
"""Run and export a full CodeScene analysis through the REST API v2.

The access token is read only from CODESCENE_TOKEN. The output directory contains
raw JSON for every successful endpoint, a human-readable summary, and a manifest
that explicitly lists unavailable endpoints. No project configuration or PM
integration credentials are exported.
"""

from __future__ import annotations

import argparse
import os
from pathlib import Path
import sys

# Support both direct workflow execution and importlib-based offline test loaders.
sys.path.insert(0, str(Path(__file__).resolve().parent))

from codescene_analysis import (
    ACTIVE_ANALYSIS_STATUSES,
    FAILURE_ANALYSIS_STATUSES,
    PollingOptions,
    latest_analysis,
    verify_full_code_health_scope,
    wait_for_new_analysis,
)
from codescene_client import (
    RETRYABLE_STATUSES,
    CodeSceneClient,
    NoRedirectHandler,
    UrllibTransport,
    normalize_api_url,
)
from codescene_common import (
    ApiError,
    ApiResponse,
    CodeSceneError,
    Json,
    TransportRequest,
    TransportResponse,
    analysis_id_of,
    utc_now,
    write_json,
)
from codescene_exporter import (
    AnalysisExporter,
    PagedExportSpec,
    _PagedExportState,
    write_artifact_readme,
)
from codescene_report import ReportData, build_markdown_report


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


def _prepare_output_dir(output_dir: Path) -> Path:
    if output_dir.exists() and any(output_dir.iterdir()):
        raise CodeSceneError(f"Output directory is not empty: {output_dir}")
    output_dir.mkdir(parents=True, exist_ok=True)
    return output_dir


def _project_id_from_environment() -> int:
    project_id_text = os.environ.get("CODESCENE_PROJECT_ID", "")
    try:
        return int(project_id_text)
    except ValueError as error:
        raise CodeSceneError("CODESCENE_PROJECT_ID must be a positive integer") from error


def _client_for_args(args: argparse.Namespace, project_id: int) -> CodeSceneClient:
    return CodeSceneClient(
        os.environ.get("CODESCENE_API_URL", ""),
        os.environ.get("CODESCENE_TOKEN", ""),
        project_id,
        allow_insecure_http=args.allow_insecure_http,
    )


def _write_trigger_response(response: ApiResponse, output_dir: Path) -> None:
    if response.raw_body:
        suffix = ".json" if isinstance(response.data, (dict, list)) else ".txt"
        (output_dir / ("trigger-response" + suffix)).write_bytes(response.raw_body)


def _trigger_analysis(
    client: CodeSceneClient,
    args: argparse.Namespace,
    output_dir: Path,
    previous_id: str | None,
) -> tuple[str, Json]:
    response = client.request(
        "POST",
        client.project_path + "/run-analysis",
        expected=(200, 201, 202, 204),
    )
    _write_trigger_response(response, output_dir)
    return wait_for_new_analysis(
        client,
        previous_id,
        output_dir,
        options=PollingOptions(
            timeout_minutes=args.timeout_minutes,
            poll_interval=args.poll_interval,
        ),
    )


def _latest_analysis_for_export(
    client: CodeSceneClient,
    previous: Json,
    previous_id: str | None,
) -> tuple[str, Json]:
    if previous is None or previous_id is None:
        raise CodeSceneError("No completed analysis exists to export")
    project = client.request("GET", client.project_path).data
    return previous_id, project


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    output_dir = _prepare_output_dir(args.output)
    started_at = utc_now()
    project_id = _project_id_from_environment()
    client = _client_for_args(args, project_id)
    scope_preflight = verify_full_code_health_scope(
        client,
        output_dir,
        user_confirmed=args.confirm_full_code_health,
    )
    previous = latest_analysis(client)
    previous_id = analysis_id_of(previous)
    if args.trigger:
        analysis_id, project = _trigger_analysis(client, args, output_dir, previous_id)
    else:
        analysis_id, project = _latest_analysis_for_export(client, previous, previous_id)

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
