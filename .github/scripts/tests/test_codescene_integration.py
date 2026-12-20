"""End-to-end offline exporter integration test."""

import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import urllib.parse

from codescene_test_support import TOKEN, cs, make_client, response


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
