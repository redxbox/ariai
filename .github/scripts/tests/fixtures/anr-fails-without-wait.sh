set -uo pipefail
source "$FUNCTIONS"
OUT="$OUT"
PKG=com.ariai.app
FAILED=0
STEP_NO=3
FAILURE_NO=0
sleep() { :; }
capture_failure() { printf 'capture:%s\n' "$1" >> "$CALLS"; }
python3() {
  printf 'python:%s\n' "$*" >> "$CALLS"
  if [[ "${1:-}" == *"ui_anr.py" ]]; then
    echo "AriAi isn't responding"
    return 0
  fi
  echo "unexpected python invocation: $*" >&2
  return 2
}
wait_for_text "Choose model" 5
status=$?
[[ "$status" -eq 1 ]]
grep -q -- "^capture:AriAi isn't responding during UI wait$" "$CALLS"
if grep -qE -- '--exact Wait|KEYCODE_BACK|dismiss' "$CALLS"; then
  echo "ANR must not be dismissed or retried" >&2
  exit 1
fi
