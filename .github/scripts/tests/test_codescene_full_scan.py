#!/usr/bin/env python3
"""Focused tests for the Markdown summary; JSON remains the authoritative export."""

import unittest

from codescene_test_support import cs


def build_report(**kwargs):
    return cs.build_markdown_report(cs.ReportData(**kwargs))


class MarkdownReportTests(unittest.TestCase):
    def test_scope_and_incomplete_export_warnings_are_preserved(self) -> None:
        report = build_report(
            analysis={"id": 11, "name": "AriAi"},
            files={"files": []},
            counts={},
            unavailable=[{"endpoint": "/projects/7/issues", "http_status": 404}],
            component_index=[],
            scope_preflight={"verification": "user-confirmed"},
            pagination={
                "files.json": {
                    "complete": False,
                    "exported_page_count": 1,
                    "max_pages": 2,
                    "record_count": 3,
                }
            },
        )

        self.assertIn("confirmed manually; API verification was unavailable", report)
        self.assertIn("Scope warning", report)
        self.assertIn("partial API export", report)
        self.assertIn("| `files.json` | 1 | 2 | 3 | INCOMPLETE |", report)
        self.assertIn("## Unavailable endpoints", report)

    def test_health_sorting_and_violation_counts_are_preserved(self) -> None:
        report = build_report(
            analysis={"id": 11},
            files={
                "files": [
                    {
                        "path": "high.kt",
                        "code_health": {"current_score": 9},
                        "change_frequency": 1,
                        "code_health_rule_violations": [
                            {"code_smell": "Complex Method", "count": 2},
                            {"code_smell": "Complex Method", "count": "bad"},
                        ],
                    },
                    {
                        "path": "low.kt",
                        "code_health": {"current_score": 4},
                        "change_frequency": 2,
                        "code_health_rule_violations": [
                            {"code_smell": "Low Cohesion", "count": 3}
                        ],
                    },
                ]
            },
            counts={"files": 2},
            unavailable=[],
            component_index=[],
        )

        self.assertLess(report.index("low.kt"), report.index("high.kt"))
        self.assertIn("| Complex Method | 3 |", report)
        self.assertIn("| Low Cohesion | 3 |", report)
        self.assertIn("| files | 2 |", report)

    def test_markdown_values_are_escaped_and_empty_sections_are_omitted(self) -> None:
        report = build_report(
            analysis={
                "id": 11,
                "analysis_repo_revisions": [{"repo": "a|b", "revision": "x\ny"}],
                "file_summary": [],
            },
            files=None,
            counts={},
            unavailable=[],
            component_index=[],
        )

        self.assertIn("| a\\|b | `x y` |", report)
        self.assertNotIn("## Files by language", report)
        self.assertNotIn("## Paginated exports", report)
        self.assertNotIn("## Architectural components", report)
        self.assertNotIn("## Unavailable endpoints", report)
        self.assertTrue(report.endswith("\n"))

    def test_report_redacts_repository_url_userinfo(self) -> None:
        report = cs.build_markdown_report(
            analysis={
                "id": 11,
                "analysis_repo_revisions": [
                    {"repo": "https://user:pass@example.com/org/ariai.git", "revision": "abc"}
                ],
            },
            files=None,
            counts={},
            unavailable=[],
            component_index=[],
        )
        self.assertNotIn("user:pass", report)
        self.assertIn("https://example.com/org/ariai.git", report)

    def test_legacy_report_keywords_match_report_data(self) -> None:
        kwargs = {
            "analysis": {"id": 11},
            "files": None,
            "counts": {},
            "unavailable": [],
            "component_index": [],
        }
        self.assertEqual(cs.build_markdown_report(**kwargs), build_report(**kwargs))

    def test_non_dict_analysis_and_missing_files_still_produce_an_index(self) -> None:
        report = build_report(
            analysis=None,
            files=None,
            counts={},
            unavailable=[],
            component_index=[],
        )

        self.assertTrue(report.startswith("# CodeScene full analysis: None\n"))
        self.assertIn("## High-level metrics", report)
        self.assertIn("## Full data", report)
        self.assertNotIn("Lowest current Code Health", report)
        self.assertNotIn("Code Health rule violations", report)


if __name__ == "__main__":
    unittest.main()
