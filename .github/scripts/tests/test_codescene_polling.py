"""Analysis polling tests."""

import json
from pathlib import Path
import tempfile
import unittest

from codescene_test_support import cs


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
                options=cs.PollingOptions(
                    timeout_minutes=1,
                    poll_interval=15,
                    clock=lambda: now[0],
                    sleep=sleep,
                ),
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
                    options=cs.PollingOptions(
                        timeout_minutes=0.001,
                        poll_interval=0.01,
                        clock=lambda: now[0],
                        sleep=sleep,
                    ),
                )

    def test_legacy_polling_keywords_remain_supported(self) -> None:
        client = PollingClient([("ok", 11, [])])
        with tempfile.TemporaryDirectory() as directory:
            analysis_id, project = cs.wait_for_new_analysis(
                client,
                "10",
                Path(directory),
                timeout_minutes=1,
                poll_interval=1,
                clock=lambda: 0,
                sleep=lambda _: None,
            )
        self.assertEqual(analysis_id, "11")
        self.assertEqual(project["analysis_status"], "ok")

    def test_new_analysis_errors_fail(self) -> None:
        client = PollingClient([("ok", 11, [{"description": "failed"}])])
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "reported errors"):
                cs.wait_for_new_analysis(
                    client,
                    "10",
                    Path(directory),
                    options=cs.PollingOptions(
                        timeout_minutes=1,
                        poll_interval=1,
                        clock=lambda: 0,
                        sleep=lambda _: None,
                    ),
                )
