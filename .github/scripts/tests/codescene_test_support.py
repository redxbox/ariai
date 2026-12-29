"""Shared fixtures for the offline CodeScene exporter tests."""

from __future__ import annotations

import importlib.util
import json
from pathlib import Path
import sys

SCRIPT_DIR = Path(__file__).resolve().parents[1]
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))
SCRIPT = SCRIPT_DIR / "codescene_full_scan.py"
SPEC = importlib.util.spec_from_file_location("codescene_full_scan", SCRIPT)
assert SPEC and SPEC.loader
cs = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = cs
SPEC.loader.exec_module(cs)

TOKEN = "secret-token"


def response(status: int, data) -> cs.TransportResponse:
    if isinstance(data, bytes):
        body = data
    elif isinstance(data, str):
        body = data.encode()
    else:
        body = json.dumps(data).encode()
    return cs.TransportResponse(status=status, body=body, headers={})


class FakeTransport:
    def __init__(self, handler):
        self.handler = handler
        self.requests: list[cs.TransportRequest] = []

    def send(self, request: cs.TransportRequest) -> cs.TransportResponse:
        self.requests.append(request)
        return self.handler(request)


def make_client(handler, *, attempts: int = 1) -> tuple[cs.CodeSceneClient, FakeTransport]:
    transport = FakeTransport(handler)
    client = cs.CodeSceneClient(
        "https://codescene.example.com/api/v2",
        TOKEN,
        7,
        transport=transport,
        sleep=lambda _: None,
        max_attempts=attempts,
    )
    return client, transport


def make_exporter(client: cs.CodeSceneClient, output: Path) -> cs.AnalysisExporter:
    return cs.AnalysisExporter(
        client,
        output,
        analysis_id="11",
        previous_analysis_id="10",
        triggered=True,
        project={"id": 7, "name": "AriAi", "analysis_status": "ok", "analysis_errors": []},
        started_at="2026-12-18T00:00:00+00:00",
    )
