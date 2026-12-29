set -euo pipefail
source "$FUNCTIONS"
OUT="$OUT"
PKG=com.ariai.app
FAILED=0
STEP_NO=9
FAILURE_NO=0

capture_failure() { printf 'capture:%s\n' "$1" >> "$CALLS"; }
sleep() {
  local mode
  mode="$(cat "$STATE/mode")"
  if [[ "$mode" == "visible-timeout" || "$mode" == "inspection-timeout" ]]; then
    SECONDS=$((SECONDS + 2))
  fi
}
python3() {
  printf 'python:%s\n' "$*" >> "$CALLS"
  local mode args count
  mode="$(cat "$STATE/mode")"
  args="$*"
  if [[ "${1:-}" == *"ui_anr.py" ]]; then
    if [[ "$mode" == "anr" ]]; then
      echo "AriAi isn't responding"
      return 0
    fi
    return 1
  fi
  if [[ "$args" != *"ui_tap.py --assert Save"* ]]; then
    echo "unexpected python invocation: $args" >&2
    return 2
  fi
  case "$mode" in
    eventual)
      count=$(($(cat "$STATE/count") + 1))
      printf '%s' "$count" > "$STATE/count"
      if (( count <= 2 )); then
        echo "VISIBLE: Save"
        return 0
      fi
      echo "not visible: Save" >&2
      return 1
      ;;
    visible-timeout)
      echo "VISIBLE: Save"
      return 0
      ;;
    inspection-timeout)
      echo "UI automation error for Save" >&2
      return 2
      ;;
    anr)
      echo "UI tap must not be attempted after an ANR" >&2
      return 2
      ;;
    *)
      echo "unknown scenario: $mode" >&2
      return 2
      ;;
  esac
}

printf 'eventual' > "$STATE/mode"
printf '0' > "$STATE/count"
CALLS="$STATE/eventual-calls.txt"
: > "$CALLS"
wait_for_absent_text "Save" 5 > "$OUT/eventual.log" 2>&1
[[ "$(cat "$STATE/count")" -eq 4 ]]
grep -q 'Confirmed absent after startup wait: Save' "$OUT/eventual.log"
if grep -q '^capture:' "$CALLS"; then
  echo "A delayed but valid absence must not capture a failure" >&2
  exit 1
fi

printf 'anr' > "$STATE/mode"
CALLS="$STATE/anr-calls.txt"
: > "$CALLS"
status=0
wait_for_absent_text "Save" 5 > "$OUT/anr.log" 2>&1 || status=$?
[[ "$status" -eq 1 ]]
grep -q "^capture:AriAi isn't responding during UI wait$" "$CALLS"
grep -q 'ANR detected' "$OUT/anr.log"
if grep -q 'ui_tap.py\|KEYCODE_BACK\|dismiss' "$CALLS"; then
  echo "ANR must fail before UI tapping or dismissal" >&2
  exit 1
fi

printf 'visible-timeout' > "$STATE/mode"
CALLS="$STATE/visible-timeout-calls.txt"
: > "$CALLS"
SECONDS=0
status=0
wait_for_absent_text "Save" 3 > "$OUT/visible-timeout.log" 2>&1 || status=$?
[[ "$status" -eq 1 ]]
grep -q 'UI absence timeout' "$OUT/visible-timeout.log"
grep -q '^capture:Save$' "$CALLS"

printf 'inspection-timeout' > "$STATE/mode"
CALLS="$STATE/inspection-timeout-calls.txt"
: > "$CALLS"
SECONDS=0
status=0
wait_for_absent_text "Save" 3 > "$OUT/inspection-timeout.log" 2>&1 || status=$?
[[ "$status" -eq 1 ]]
grep -q 'retrying without assuming absence' "$OUT/inspection-timeout.log"
grep -q 'UI absence timeout' "$OUT/inspection-timeout.log"
grep -q '^capture:Save$' "$CALLS"
if grep -q 'Confirmed absent' "$OUT/inspection-timeout.log"; then
  echo "An inspection error must never count as absence" >&2
  exit 1
fi

printf 'absence wait scenarios passed\n'
