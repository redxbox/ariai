"""Focused regressions for state transitions and evidence retention in smoke.sh."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "smoke.sh"
FIXTURES = Path(__file__).resolve().parent / "fixtures"


class SmokeScriptTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary_directory = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary_directory.name)
        source = SCRIPT.read_text()
        start = source.index("adb() {")
        end = source.index('echo "::notice title=Smoke bootstrap::Waiting')
        self.functions = self.root / "functions.sh"
        self.functions.write_text(source[start:end])
        self.state = self.root / "state"
        self.state.mkdir()
        self.out = self.root / "out"
        self.out.mkdir()
        self.calls = self.root / "calls.txt"
        self.calls.touch()

    def tearDown(self) -> None:
        self.temporary_directory.cleanup()

    def run_bash(self, body: str) -> subprocess.CompletedProcess[str]:
        env = os.environ.copy()
        env.update(
            FUNCTIONS=str(self.functions),
            STATE=str(self.state),
            OUT=str(self.out),
            CALLS=str(self.calls),
        )
        return subprocess.run(
            ["bash", "-c", body],
            env=env,
            capture_output=True,
            text=True,
            timeout=20,
            check=False,
        )

    def assert_bash_success(self, result: subprocess.CompletedProcess[str]) -> None:
        self.assertEqual(
            result.returncode,
            0,
            f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}\ncalls:\n{self.calls.read_text()}",
        )

    def test_video_cancel_returns_to_composer_without_an_extra_back(self) -> None:
        scenario = (FIXTURES / "video-cancel-scenario.sh").read_text()
        result = self.run_bash(scenario)
        self.assert_bash_success(result)
        self.assertIn("Confirmed absent: This provider may not support video", result.stdout)
        self.assertIn("tapped 'Add to message'", result.stdout)

    def test_anr_during_ui_wait_fails_without_wait_or_dismissal(self) -> None:
        scenario = (FIXTURES / "anr-fails-without-wait.sh").read_text()
        result = self.run_bash(scenario)
        self.assert_bash_success(result)
        self.assertIn("failing without dismissing or retrying the dialog", result.stdout)

    def test_absence_wait_is_stable_and_preserves_failure_semantics(self) -> None:
        scenario = (FIXTURES / "absence-wait-scenarios.sh").read_text()
        result = self.run_bash(scenario)
        self.assert_bash_success(result)
        self.assertIn("absence wait scenarios passed", result.stdout)

    def test_repeated_failure_captures_do_not_overwrite_evidence(self) -> None:
        (self.state / "counter").write_text("0")
        result = self.run_bash(
            r'''
set -euo pipefail
source "$FUNCTIONS"
PKG=com.ariai.app
STEP_NO=7
FAILURE_NO=0
shot() { printf 'shot:%s\n' "$1" >> "$CALLS"; }
adb_diagnostic() {
  local count=$(($(cat "$STATE/counter") + 1))
  printf '%s' "$count" > "$STATE/counter"
  printf 'diagnostic-%s:%s\n' "$count" "$*"
  return 0
}
capture_failure "Repeated"
first="$(cat "$OUT/failure-01-step-7-logcat.txt")"
capture_failure "Repeated"
second="$(cat "$OUT/failure-02-step-7-logcat.txt")"
[[ "$first" != "$second" ]]
[[ "$FAILURE_NO" -eq 2 ]]
[[ -f "$OUT/failure-01-step-7-events.txt" ]]
[[ -f "$OUT/failure-02-step-7-events.txt" ]]
grep -q -- '^shot:failure-01-step-7-Repeated' "$CALLS"
grep -q -- '^shot:failure-02-step-7-Repeated' "$CALLS"
'''
        )
        self.assert_bash_success(result)


if __name__ == "__main__":
    unittest.main()
