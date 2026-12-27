"""Focused regressions for state transitions and evidence retention in smoke.sh."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "smoke.sh"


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
        result = self.run_bash(
            r'''
set -euo pipefail
source "$FUNCTIONS"
OUT="$OUT"
PKG=com.ariai.app
FAILED=0
STEP_NO=5
FAILURE_NO=0
sleep() { :; }
capture_failure() { printf 'capture:%s\n' "$1" >> "$CALLS"; }
adb() {
  printf 'adb:%s\n' "$*" >> "$CALLS"
  if [[ "$*" == "shell dumpsys activity activities" ]]; then
    if [[ -f "$STATE/main" ]]; then
      printf 'topResumedActivity=ActivityRecord{1 u0 %s/.MainActivity t1}\n' "$PKG"
    else
      printf 'topResumedActivity=ActivityRecord{2 u0 com.android.launcher3/.uioverrides.QuickstepLauncher t2}\n'
    fi
  fi
  return 0
}
python3() {
  printf 'python:%s\n' "$*" >> "$CALLS"
  local args="$*"
  if [[ "$args" == *"This provider may not support video"* ]]; then
    if [[ -f "$STATE/video-warning" ]]; then
      echo "VISIBLE: This provider may not support video"
      return 0
    fi
    echo "not found: This provider may not support video"
    return 1
  fi
  if [[ "$args" == *"Video input is supported by Gemini providers"* || "$args" == *"--assert --scroll Continue"* ]]; then
    [[ -f "$STATE/video-warning" ]] || return 1
    echo "VISIBLE: disclosure"
    return 0
  fi
  if [[ "$args" == *"--exact Cancel"* ]]; then
    [[ -f "$STATE/video-warning" ]] || return 1
    rm "$STATE/video-warning"
    touch "$STATE/cancelled"
    echo "tapped 'Cancel' at (420, 1099)"
    return 0
  fi
  if [[ "$args" == *"--assert Choose model"* ]]; then
    [[ -f "$STATE/main" && -f "$STATE/cancelled" ]] || return 1
    echo "VISIBLE: Choose model"
    return 0
  fi
  if [[ "$args" == *".github/scripts/ui_tap.py Add to message"* ]]; then
    [[ -f "$STATE/main" && -f "$STATE/cancelled" && ! -f "$STATE/video-warning" ]] || return 1
    echo "tapped 'Add to message' at (79, 1637)"
    return 0
  fi
  echo "unexpected python invocation: $args" >&2
  return 2
}
touch "$STATE/main" "$STATE/video-warning"
tap "Add to message"
[[ -f "$STATE/cancelled" ]]
[[ ! -f "$STATE/video-warning" ]]
if grep -q 'KEYCODE_BACK' "$CALLS"; then
  echo "Cancel must not be followed by an extra Back" >&2
  exit 1
fi
grep -q -- '--assert This provider may not support video' "$CALLS"
grep -q -- '--assert Choose model' "$CALLS"
grep -q -- 'adb:shell dumpsys activity activities' "$CALLS"
if grep -q '^capture:' "$CALLS"; then
  echo "The valid Cancel transition must not capture a failure" >&2
  exit 1
fi
'''
        )
        self.assert_bash_success(result)
        self.assertIn("Confirmed absent: This provider may not support video", result.stdout)
        self.assertIn("tapped 'Add to message'", result.stdout)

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
