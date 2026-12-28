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
