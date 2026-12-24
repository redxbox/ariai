"""Paged export tests."""

import json
from pathlib import Path
import tempfile
import unittest
import urllib.parse

from codescene_test_support import cs, make_client, make_exporter, response


def export_paged(exporter, spec):
    return exporter.export_paged(spec)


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
            result = export_paged(
                exporter,
                cs.PagedExportSpec(
                    "/projects/7/analyses/11/files",
                    "files",
                    "files.json",
                    query={"page_size": 200},
                    required=True,
                ),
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
                export_paged(
                    exporter,
                    cs.PagedExportSpec(
                        "/projects/7/analyses/11/files",
                        "files",
                        "files.json",
                        required=True,
                    ),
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
                export_paged(
                    exporter,
                    cs.PagedExportSpec(
                        "/projects/7/analyses/11/files",
                        "files",
                        "files.json",
                        required=True,
                    ),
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
            regular = export_paged(
                exporter,
                cs.PagedExportSpec(
                    "/projects/7/analyses/11/technical-debt",
                    "result",
                    "technical-debt.json",
                ),
            )
            targets = export_paged(
                exporter,
                cs.PagedExportSpec(
                    "/projects/7/analyses/11/technical-debt",
                    "result",
                    "technical-debt-refactoring-targets.json",
                    query={"refactoring_targets": "true"},
                ),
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

    def test_legacy_export_arguments_match_paged_spec(self) -> None:
        def handler(request):
            return response(200, {"page": 1, "max_pages": 1, "files": [{"path": "a"}]})

        client, _ = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            exporter = make_exporter(client, Path(directory))
            legacy = exporter.export_paged(
                "/projects/7/analyses/11/files",
                "files",
                "files.json",
                required=True,
            )
        client, _ = make_client(handler)
        with tempfile.TemporaryDirectory() as directory:
            exporter = make_exporter(client, Path(directory))
            specified = exporter.export_paged(
                cs.PagedExportSpec(
                    "/projects/7/analyses/11/files",
                    "files",
                    "files.json",
                    required=True,
                )
            )
        self.assertEqual(legacy, specified)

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
            result = export_paged(
                exporter,
                cs.PagedExportSpec(
                    "/projects/7/analyses/11/technical-debt",
                    "result",
                    "technical-debt.json",
                ),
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
