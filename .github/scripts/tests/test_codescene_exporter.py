"""Artifact exporter tests."""

import json
from pathlib import Path
import tempfile
import unittest
import urllib.parse

from codescene_test_support import TOKEN, cs, make_client, make_exporter, response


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

    def test_repository_url_userinfo_is_redacted_from_artifact(self) -> None:
        def handler(request):
            return response(
                200,
                [
                    {
                        "name": "ariai",
                        "url": "https://user:pass@example.com/org/ariai.git",
                        "nested": {"clone": "ssh://git:secret@example.com/org/ariai.git"},
                        "public": "https://example.com/org/ariai.git",
                        "description": "see https://other:token@example.com/repo",
                    }
                ],
            )

        client, _ = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            exporter = make_exporter(client, output)
            result = exporter.export_optional("/projects/7/repositories", "repositories.json")
            saved_text = (output / "repositories.json").read_text(encoding="utf-8")
            saved = json.loads(saved_text)

        self.assertEqual(result, saved)
        self.assertNotIn("user:pass", saved_text)
        self.assertNotIn("git:secret", saved_text)
        self.assertNotIn("other:token", saved_text)
        self.assertEqual(saved[0]["url"], "https://example.com/org/ariai.git")
        self.assertEqual(saved[0]["nested"]["clone"], "ssh://example.com/org/ariai.git")
        self.assertEqual(saved[0]["public"], "https://example.com/org/ariai.git")
        self.assertEqual(saved[0]["description"], "see https://example.com/repo")
