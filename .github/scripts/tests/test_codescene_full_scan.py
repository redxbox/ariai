#!/usr/bin/env python3
"""Offline tests for the CodeScene full-scan exporter; no credentials required."""

from __future__ import annotations

import importlib.util
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import sys
import tempfile
import threading
import unittest
from unittest import mock
import urllib.parse


SCRIPT = Path(__file__).resolve().parents[1] / "codescene_full_scan.py"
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


class TransportSecurityTests(unittest.TestCase):
    def test_redirect_destination_is_never_contacted(self) -> None:
        landing_calls = []

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                if self.path == "/start":
                    self.send_response(302)
                    self.send_header("Location", f"http://127.0.0.1:{self.server.server_port}/landing")
                    self.end_headers()
                    return
                landing_calls.append(self.path)
                self.send_response(200)
                self.end_headers()
                self.wfile.write(b"{}")

            def log_message(self, *args):
                pass

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            transport = cs.UrllibTransport()
            result = transport.send(
                cs.TransportRequest(
                    method="GET",
                    url=f"http://127.0.0.1:{server.server_port}/start",
                    headers={"Authorization": f"Bearer {TOKEN}"},
                    timeout=5,
                )
            )
            self.assertEqual(result.status, 302)
            self.assertEqual(landing_calls, [])
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=5)


class NormalizeApiUrlTests(unittest.TestCase):
    def test_cloud_root_gets_v2_prefix(self) -> None:
        self.assertEqual(
            cs.normalize_api_url("https://api.codescene.io/"),
            "https://api.codescene.io/v2",
        )

    def test_on_prem_root_gets_api_v2_prefix(self) -> None:
        self.assertEqual(
            cs.normalize_api_url("https://codescene.example.com"),
            "https://codescene.example.com/api/v2",
        )

    def test_explicit_versioned_url_is_preserved(self) -> None:
        self.assertEqual(
            cs.normalize_api_url("https://example.com/codescene/api/v2/"),
            "https://example.com/codescene/api/v2",
        )

    def test_insecure_or_ambiguous_urls_are_rejected(self) -> None:
        for value in (
            "http://codescene.example.com/api/v2",
            "https://user:pass@codescene.example.com/api/v2",
            "https://codescene.example.com/not-the-api",
            "https://codescene.example.com/api/v2?token=x",
            "",
        ):
            with self.subTest(value=value), self.assertRaises(cs.CodeSceneError):
                cs.normalize_api_url(value)


class ClientTests(unittest.TestCase):
    def test_error_message_redacts_token(self) -> None:
        client, _ = make_client(lambda _: response(401, {"error": TOKEN}))
        with self.assertRaises(cs.ApiError) as caught:
            client.request("GET", "/projects/7")
        self.assertNotIn(TOKEN, str(caught.exception))
        self.assertIn("***", str(caught.exception))
        self.assertEqual(caught.exception.status, 401)

    def test_successful_response_is_also_redacted_before_artifact_export(self) -> None:
        client, _ = make_client(lambda _: response(200, {"echo": TOKEN}))
        result = client.request("GET", "/projects/7")
        self.assertEqual(result.data, {"echo": "***"})
        self.assertNotIn(TOKEN.encode(), result.raw_body)

    def test_retryable_response_is_retried(self) -> None:
        calls = 0

        def handler(_):
            nonlocal calls
            calls += 1
            return response(503, {"error": "busy"}) if calls == 1 else response(200, {"id": 7})

        sleeps: list[float] = []
        transport = FakeTransport(handler)
        client = cs.CodeSceneClient(
            "https://codescene.example.com/api/v2",
            TOKEN,
            7,
            transport=transport,
            sleep=sleeps.append,
            max_attempts=2,
        )
        result = client.request("GET", "/projects/7")
        self.assertEqual(result.data, {"id": 7})
        self.assertEqual(calls, 2)
        self.assertEqual(sleeps, [1.0])


class PagedExportTests(unittest.TestCase):
    def test_all_pages_and_item_fields_are_preserved(self) -> None:
        def handler(request):
            parsed = urllib.parse.urlsplit(request.url)
            page = int(urllib.parse.parse_qs(parsed.query)["page"][0])
            return response(
                200,
                {
                    "page": page,
                    "max_pages": 3,
                    "files": [{"path": f"file-{page}", "nested": {"page": page}}],
                },
            )

        client, transport = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            exporter = make_exporter(client, output)
            result = exporter.export_paged(
                "/projects/7/analyses/11/files",
                "files",
                "files.json",
                query={"page_size": 200},
                required=True,
            )
            self.assertEqual([item["path"] for item in result["files"]], ["file-1", "file-2", "file-3"])
            self.assertEqual(result["files"][1]["nested"], {"page": 2})
            self.assertEqual(result["exported_page_count"], 3)
            self.assertEqual(exporter.counts["files"], 3)
            saved = json.loads((output / "files.json").read_text())
            self.assertEqual(saved, result)

        pages = [
            urllib.parse.parse_qs(urllib.parse.urlsplit(request.url).query)["page"][0]
            for request in transport.requests
        ]
        self.assertEqual(pages, ["1", "2", "3"])

    def test_empty_page_before_max_pages_fails_required_export(self) -> None:
        def handler(request):
            page = int(urllib.parse.parse_qs(urllib.parse.urlsplit(request.url).query)["page"][0])
            return response(200, {"page": page, "max_pages": 2, "files": []})

        client, _ = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            exporter = make_exporter(client, Path(directory))
            with self.assertRaises(cs.CodeSceneError):
                exporter.export_paged(
                    "/projects/7/analyses/11/files",
                    "files",
                    "files.json",
                    required=True,
                )

    def test_page_number_mismatch_fails_required_export(self) -> None:
        def handler(request):
            return response(
                200,
                {"page": 1, "max_pages": 2, "files": [{"path": "repeated"}]},
            )

        client, _ = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            exporter = make_exporter(client, Path(directory))
            with self.assertRaisesRegex(cs.CodeSceneError, "returned page 1"):
                exporter.export_paged(
                    "/projects/7/analyses/11/files",
                    "files",
                    "files.json",
                    required=True,
                )

    def test_result_key_pages_preserve_query_and_output_counts(self) -> None:
        def handler(request):
            parsed = urllib.parse.urlsplit(request.url)
            query = urllib.parse.parse_qs(parsed.query)
            page = int(query["page"][0])
            return response(
                200,
                {
                    "page": page,
                    "max_pages": 2,
                    "result": [{"page": page}],
                },
            )

        client, transport = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            exporter = make_exporter(client, output)
            regular = exporter.export_paged(
                "/projects/7/analyses/11/technical-debt",
                "result",
                "technical-debt.json",
            )
            targets = exporter.export_paged(
                "/projects/7/analyses/11/technical-debt",
                "result",
                "technical-debt-refactoring-targets.json",
                query={"refactoring_targets": "true"},
            )
            exporter.write_manifest()
            manifest = json.loads((output / "export-manifest.json").read_text())

        self.assertEqual([item["page"] for item in regular["result"]], [1, 2])
        self.assertEqual([item["page"] for item in targets["result"]], [1, 2])
        self.assertEqual(exporter.counts["technical-debt"], 2)
        self.assertEqual(exporter.counts["technical-debt-refactoring-targets"], 2)
        queries = [
            urllib.parse.parse_qs(urllib.parse.urlsplit(request.url).query)
            for request in transport.requests
        ]
        self.assertEqual(len(queries), 4)
        for query in queries[:2]:
            self.assertNotIn("refactoring_targets", query)
        for query in queries[2:]:
            self.assertEqual(query["refactoring_targets"], ["true"])
        self.assertEqual(
            manifest["pagination"]["technical-debt.json"]["exported_page_count"],
            2,
        )
        self.assertEqual(
            manifest["pagination"]["technical-debt-refactoring-targets.json"]["exported_page_count"],
            2,
        )
        self.assertTrue(manifest["api_export_complete"])
        self.assertEqual(manifest["incomplete_exports"], [])

    def test_optional_later_page_failure_is_explicitly_incomplete(self) -> None:
        def handler(request):
            parsed = urllib.parse.urlsplit(request.url)
            page = int(urllib.parse.parse_qs(parsed.query)["page"][0])
            if page == 2:
                return response(500, {"error": "page failed"})
            return response(
                200,
                {"page": 1, "max_pages": 2, "result": [{"id": "first"}]},
            )

        client, _ = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            exporter = make_exporter(client, output)
            result = exporter.export_paged(
                "/projects/7/analyses/11/technical-debt",
                "result",
                "technical-debt.json",
            )
            self.assertIsNone(result)
            self.assertFalse((output / "technical-debt.json").exists())
            exporter.write_manifest()
            manifest = json.loads((output / "export-manifest.json").read_text())

        state = manifest["pagination"]["technical-debt.json"]
        self.assertFalse(manifest["api_export_complete"])
        self.assertFalse(manifest["pagination_complete"])
        self.assertEqual(state["exported_page_count"], 1)
        self.assertEqual(state["max_pages"], 2)
        self.assertEqual(state["record_count"], 1)
        self.assertFalse(state["complete"])
        self.assertEqual(manifest["incomplete_exports"], [state])


class ScopePreflightTests(unittest.TestCase):
    def test_api_verified_full_scan_and_no_config_secret_is_saved(self) -> None:
        client, _ = make_client(
            lambda _: response(
                200,
                {
                    "config": {
                        "scan-all-code-in-project": True,
                        "pm": {"password": "do-not-export"},
                    }
                },
            )
        )
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            result = cs.verify_full_code_health_scope(client, output, user_confirmed=False)
            saved = (output / "scope-preflight.json").read_text()
        self.assertEqual(result["verification"], "api-verified")
        self.assertTrue(result["full_code_health_scope_verified"])
        self.assertNotIn("do-not-export", saved)
        self.assertNotIn("pm", saved)

    def test_explicit_false_cannot_be_overridden_by_confirmation(self) -> None:
        client, _ = make_client(
            lambda _: response(200, {"config": {"scan-all-code-in-project": False}})
        )
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "disabled"):
                cs.verify_full_code_health_scope(client, Path(directory), user_confirmed=True)

    def test_unavailable_config_requires_explicit_confirmation(self) -> None:
        client, _ = make_client(lambda _: response(403, {"error": "forbidden"}))
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "Cannot verify"):
                cs.verify_full_code_health_scope(client, Path(directory), user_confirmed=False)
        with tempfile.TemporaryDirectory() as directory:
            result = cs.verify_full_code_health_scope(client, Path(directory), user_confirmed=True)
        self.assertEqual(result["verification"], "user-confirmed")
        self.assertFalse(result["full_code_health_scope_verified"])

    def test_missing_setting_also_requires_confirmation(self) -> None:
        client, _ = make_client(lambda _: response(200, {"config": {}}))
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "Cannot verify"):
                cs.verify_full_code_health_scope(client, Path(directory), user_confirmed=False)


class PollingClient:
    project_path = "/projects/7"

    def __init__(self, rounds: list[tuple[str, int | None, list]]) -> None:
        self.rounds = rounds
        self.index = 0

    def request(self, method, path, **kwargs):
        status, analysis_id, errors = self.rounds[min(self.index, len(self.rounds) - 1)]
        if path == self.project_path:
            data = {"id": 7, "analysis_status": status, "analysis_errors": errors}
        elif path == self.project_path + "/analyses/latest":
            data = {"id": analysis_id} if analysis_id is not None else None
            if analysis_id is None:
                return cs.ApiResponse(404, {"error": "not found"}, b"{}")
            self.index += 1
        else:
            raise AssertionError(path)
        return cs.ApiResponse(200, data, b"{}")


class PollingTests(unittest.TestCase):
    def test_waits_for_new_id_and_terminal_status(self) -> None:
        client = PollingClient([("ok", 10, []), ("running", 11, []), ("ok", 11, [])])
        now = [0.0]
        sleeps: list[float] = []

        def sleep(seconds):
            sleeps.append(seconds)
            now[0] += seconds

        with tempfile.TemporaryDirectory() as directory:
            analysis_id, project = cs.wait_for_new_analysis(
                client,
                "10",
                Path(directory),
                timeout_minutes=1,
                poll_interval=15,
                clock=lambda: now[0],
                sleep=sleep,
            )
            status = json.loads((Path(directory) / "polling-status.json").read_text())
        self.assertEqual(analysis_id, "11")
        self.assertEqual(project["analysis_status"], "ok")
        self.assertEqual(sleeps, [15, 15])
        self.assertTrue(status["new_analysis_detected"])

    def test_old_ok_analysis_does_not_count_as_new_scan(self) -> None:
        client = PollingClient([("ok", 10, [])])
        now = [0.0]

        def sleep(seconds):
            now[0] += seconds

        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "Timed out"):
                cs.wait_for_new_analysis(
                    client,
                    "10",
                    Path(directory),
                    timeout_minutes=0.001,
                    poll_interval=0.01,
                    clock=lambda: now[0],
                    sleep=sleep,
                )

    def test_new_analysis_errors_fail(self) -> None:
        client = PollingClient([("ok", 11, [{"description": "failed"}])])
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "reported errors"):
                cs.wait_for_new_analysis(
                    client,
                    "10",
                    Path(directory),
                    timeout_minutes=1,
                    poll_interval=1,
                    clock=lambda: 0,
                    sleep=lambda _: None,
                )


class ExporterTests(unittest.TestCase):
    def test_export_marks_unavailable_endpoints_and_handles_null_health(self) -> None:
        analysis = {
            "id": 11,
            "project_id": 7,
            "name": "AriAi full scan",
            "readable_analysis_time": "2026-12-18 10:00 UTC",
            "high_level_metrics": {"code_health_weighted_average_current": 8.2},
            "summary": {"commits": 2},
            "file_summary": [],
            "analysis_repo_revisions": [{"repo": "ariai", "revision": "abc123"}],
        }
        files = {
            "page": 1,
            "max_pages": 1,
            "files": [
                {
                    "path": "app/src/Main.kt",
                    "code_health": {"current_score": 4.5},
                    "lines_of_code": 100,
                    "number_of_defects": 2,
                    "change_frequency": 9,
                    "code_health_rule_violations": [{"code_smell": "Complex Method", "count": 2}],
                },
                {"path": "README.md", "code_health": None},
            ],
        }

        def handler(request):
            path = urllib.parse.urlsplit(request.url).path
            prefix = "/api/v2"
            route = path[len(prefix):]
            if route == "/projects/7/analyses/11":
                return response(200, analysis)
            if route == "/projects/7/analyses/11/files":
                return response(200, files)
            if route in {
                "/projects/7/analyses/11/components",
                "/projects/7/analyses/11/commits",
                "/projects/7/analyses/11/issues",
            }:
                key = route.rsplit("/", 1)[-1]
                return response(200, {"page": 1, "max_pages": 1, key: []})
            return response(404, {"error": "not available"})

        client, _ = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            exporter = make_exporter(client, output)
            exported_analysis, exported_files = exporter.run()
            exporter.write_report(exported_analysis, exported_files)
            cs.write_artifact_readme(output)
            exporter.write_manifest()

            manifest = json.loads((output / "export-manifest.json").read_text())
            report = (output / "report.md").read_text()
            self.assertFalse(manifest["api_export_complete"])
            self.assertTrue(manifest["unavailable_endpoints"])
            self.assertEqual(manifest["counts"]["files"], 2)
            self.assertIn("partial", report)
            self.assertIn("app/src/Main.kt", report)
            self.assertIn("Complex Method", report)
            for path in output.rglob("*"):
                if path.is_file():
                    self.assertNotIn(TOKEN, path.read_text(encoding="utf-8"))

    def test_component_details_files_and_experience_are_exported(self) -> None:
        def handler(request):
            path = urllib.parse.urlsplit(request.url).path
            if path.endswith("/components/Core%2FApp"):
                return response(200, {"name": "Core/App", "system_health": {"current_score": 7}})
            if path.endswith("/components/Core%2FApp/files"):
                return response(
                    200,
                    {"page": 1, "max_pages": 1, "files": [{"path": "Core/App/Main.kt"}]},
                )
            if path.endswith("/components/Core%2FApp/experience/languages"):
                return response(200, [{"language": "Kotlin"}])
            return response(404, {"error": path})

        client, _ = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            exporter = make_exporter(client, output)
            exporter._export_components([{"name": "Core/App", "ref": "/components/Core%2FApp"}])
            index = json.loads((output / "component-details-index.json").read_text())
            self.assertEqual(index[0]["status"], "exported")
            self.assertEqual(index[0]["file_count"], 1)
            self.assertTrue((output / index[0]["details_file"]).is_file())
            self.assertTrue((output / index[0]["files_file"]).is_file())
            self.assertTrue((output / index[0]["experience_file"]).is_file())


class MainIntegrationTests(unittest.TestCase):
    def test_main_triggers_new_full_scan_and_writes_complete_manifest(self) -> None:
        triggered = False
        analysis = {
            "id": 11,
            "project_id": 7,
            "name": "AriAi",
            "readable_analysis_time": "2026-12-18 10:00 UTC",
            "high_level_metrics": {"code_health_weighted_average_current": 8.5},
            "summary": {"commits": 1},
            "file_summary": [],
            "analysis_repo_revisions": [],
        }

        def handler(request):
            nonlocal triggered
            route = urllib.parse.urlsplit(request.url).path.removeprefix("/api/v2")
            if request.method == "POST" and route == "/projects/7/run-analysis":
                triggered = True
                return response(202, {"status": "scheduled"})
            if route == "/projects/7/export/configuration/json":
                return response(200, {"config": {"scan-all-code-in-project": True}})
            if route == "/projects/7/analyses/latest":
                return response(200, {"id": 11 if triggered else 10})
            if route == "/projects/7":
                return response(200, {"id": 7, "analysis_status": "ok", "analysis_errors": []})
            if route == "/projects/7/analyses/11":
                return response(200, analysis)
            if route == "/projects/7/analyses/11/files":
                return response(
                    200,
                    {
                        "page": 1,
                        "max_pages": 1,
                        "files": [
                            {
                                "path": "app/src/Main.kt",
                                "code_health": {"current_score": 8.5},
                                "change_frequency": 1,
                            }
                        ],
                    },
                )
            if route in {
                "/projects/7/analyses/11/components",
                "/projects/7/analyses/11/commits",
                "/projects/7/analyses/11/issues",
            }:
                key = route.rsplit("/", 1)[-1]
                return response(200, {"page": 1, "max_pages": 1, key: []})
            if route.endswith("author-statistics") or route.endswith("branch-statistics"):
                return response(200, [])
            if route.endswith("experience/languages") or route.endswith("/repositories"):
                return response(200, [])
            if route.endswith("commit-activity"):
                return response(200, {"commit_activity_trend": []})
            if route.endswith("/technical-debt"):
                query = urllib.parse.parse_qs(urllib.parse.urlsplit(request.url).query)
                page = int(query.get("page", ["1"])[0])
                if query.get("refactoring_targets") == ["true"]:
                    return response(
                        200,
                        {"page": page, "max_pages": 1, "result": [{"target": page}]},
                    )
                return response(
                    200,
                    {"page": page, "max_pages": 2, "result": [{"debt": page}]},
                )
            return response(200, {})

        client, _ = make_client(handler)
        environment = {
            "CODESCENE_API_URL": "https://codescene.example.com/api/v2",
            "CODESCENE_PROJECT_ID": "7",
            "CODESCENE_TOKEN": TOKEN,
        }
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "report"
            with mock.patch.object(cs, "CodeSceneClient", return_value=client), mock.patch.dict(
                os.environ, environment, clear=False
            ):
                result = cs.main(
                    [
                        "--output",
                        str(output),
                        "--trigger",
                        "--timeout-minutes",
                        "1",
                        "--poll-interval",
                        "0.01",
                    ]
                )
            manifest = json.loads((output / "export-manifest.json").read_text())
            self.assertEqual(result, 0)
            self.assertTrue(triggered)
            self.assertEqual(manifest["previous_analysis_id"], "10")
            self.assertEqual(manifest["analysis_id"], "11")
            self.assertTrue(manifest["triggered_new_analysis"])
            self.assertTrue(manifest["api_export_complete"])
            self.assertEqual(manifest["full_code_health_scope"]["verification"], "api-verified")
            self.assertEqual(manifest["counts"]["technical-debt"], 2)
            self.assertEqual(manifest["counts"]["technical-debt-refactoring-targets"], 1)
            self.assertEqual(
                manifest["pagination"]["technical-debt.json"]["exported_page_count"],
                2,
            )
            technical_debt = json.loads((output / "technical-debt.json").read_text())
            self.assertEqual([item["debt"] for item in technical_debt["result"]], [1, 2])
            self.assertTrue((output / "trigger-response.json").is_file())
            self.assertTrue((output / "scope-preflight.json").is_file())
            for path in output.rglob("*"):
                if path.is_file():
                    self.assertNotIn(TOKEN, path.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
