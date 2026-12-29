"""End-to-end offline exporter integration test."""

from functools import partial
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import urllib.parse

from codescene_test_support import TOKEN, cs, make_client, response


class _FakeMainApi:
    def __init__(self) -> None:
        self.triggered = False
        self.analysis = {
            "id": 11,
            "project_id": 7,
            "name": "AriAi",
            "readable_analysis_time": "2026-12-18 10:00 UTC",
            "high_level_metrics": {"code_health_weighted_average_current": 8.5},
            "summary": {"commits": 1},
            "file_summary": [],
            "analysis_repo_revisions": [],
        }

    def handler(self, request):
        route = urllib.parse.urlsplit(request.url).path.removeprefix("/api/v2")
        if request.method == "POST" and route == "/projects/7/run-analysis":
            self.triggered = True
            return response(202, {"status": "scheduled"})
        return self._get(route, request)

    def _get(self, route: str, request):
        exact_handler = self._exact_routes().get(route)
        if exact_handler is not None:
            return exact_handler()
        if route in {
            "/projects/7/analyses/11/components",
            "/projects/7/analyses/11/commits",
            "/projects/7/analyses/11/issues",
        }:
            key = route.rsplit("/", 1)[-1]
            return response(200, {"page": 1, "max_pages": 1, key: []})
        return self._suffix_response(route, request)

    def _exact_routes(self):
        return {
            "/projects/7/export/configuration/json": partial(
                response, 200, {"config": {"scan-all-code-in-project": True}}
            ),
            "/projects/7/analyses/latest": self._latest_analysis,
            "/projects/7": partial(
                response,
                200,
                {"id": 7, "analysis_status": "ok", "analysis_errors": []},
            ),
            "/projects/7/analyses/11": partial(response, 200, self.analysis),
            "/projects/7/analyses/11/files": partial(response, 200, self._files_page()),
        }

    def _latest_analysis(self):
        return response(200, {"id": 11 if self.triggered else 10})

    @staticmethod
    def _files_page():
        return {
            "page": 1,
            "max_pages": 1,
            "files": [
                {
                    "path": "app/src/Main.kt",
                    "code_health": {"current_score": 8.5},
                    "change_frequency": 1,
                }
            ],
        }

    def _suffix_response(self, route: str, request):
        for suffix, handler in self._suffix_routes():
            if route.endswith(suffix):
                return handler(request)
        return response(200, {})

    def _suffix_routes(self):
        return (
            ("author-statistics", self._empty_list),
            ("branch-statistics", self._empty_list),
            ("experience/languages", self._empty_list),
            ("/repositories", self._empty_list),
            ("commit-activity", self._commit_activity),
            ("/technical-debt", self._technical_debt),
        )

    @staticmethod
    def _empty_list(_):
        return response(200, [])

    @staticmethod
    def _commit_activity(_):
        return response(200, {"commit_activity_trend": []})

    @staticmethod
    def _technical_debt(request):
        query = urllib.parse.parse_qs(urllib.parse.urlsplit(request.url).query)
        page = int(query.get("page", ["1"])[0])
        if query.get("refactoring_targets") == ["true"]:
            return response(200, {"page": page, "max_pages": 1, "result": [{"target": page}]})
        return response(200, {"page": page, "max_pages": 2, "result": [{"debt": page}]})


class MainIntegrationTests(unittest.TestCase):
    def test_main_triggers_new_full_scan_and_writes_complete_manifest(self) -> None:
        api = _FakeMainApi()
        client, _ = make_client(api.handler)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "report"
            result = self._run_main(client, output)
            manifest = json.loads((output / "export-manifest.json").read_text())
            self._assert_complete_export(api, output, result, manifest)

    def _run_main(self, client, output: Path) -> int:
        environment = {
            "CODESCENE_API_URL": "https://codescene.example.com/api/v2",
            "CODESCENE_PROJECT_ID": "7",
            "CODESCENE_TOKEN": TOKEN,
        }
        with mock.patch.object(cs, "CodeSceneClient", return_value=client), mock.patch.dict(
            os.environ, environment, clear=False
        ):
            return cs.main(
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

    def _assert_complete_export(self, api, output: Path, result: int, manifest) -> None:
        self.assertEqual(result, 0)
        self.assertTrue(api.triggered)
        self.assertEqual(manifest["previous_analysis_id"], "10")
        self.assertEqual(manifest["analysis_id"], "11")
        self.assertTrue(manifest["triggered_new_analysis"])
        self.assertTrue(manifest["api_export_complete"])
        self.assertEqual(manifest["full_code_health_scope"]["verification"], "api-verified")
        self.assertEqual(manifest["counts"]["technical-debt"], 2)
        self.assertEqual(manifest["counts"]["technical-debt-refactoring-targets"], 1)
        self.assertEqual(manifest["pagination"]["technical-debt.json"]["exported_page_count"], 2)
        technical_debt = json.loads((output / "technical-debt.json").read_text())
        self.assertEqual([item["debt"] for item in technical_debt["result"]], [1, 2])
        self.assertTrue((output / "trigger-response.json").is_file())
        self.assertTrue((output / "scope-preflight.json").is_file())
        self._assert_no_token(output)

    def _assert_no_token(self, output: Path) -> None:
        for path in output.rglob("*"):
            if path.is_file():
                self.assertNotIn(TOKEN, path.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
