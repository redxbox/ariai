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
from codescene_exporter import AnalysisExporter, _PagedExportState, write_artifact_readme
from codescene_report import build_markdown_report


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
