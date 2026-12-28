#!/usr/bin/env bash
# Walks every user-reachable screen and the major chat/settings/provider sheets on an Android emulator.
# External provider calls are skipped by default. A one-shot commit-message gate opts into an isolated
# RadoxAI-compatible model-list/repository-review test; its key is never written to screenshots, UI dumps or logs.
set -euo pipefail
# Keep the Actions secret out of ordinary adb/logging subprocesses; pass it only to the
# isolated live-test helper when the one-shot commit-message gate is enabled.
LIVE_API_KEY="${ARIAI_TEST_API_KEY:-}"
unset ARIAI_TEST_API_KEY
PKG=com.ariai.app
APK=app/build/outputs/apk/debug/app-debug.apk
OUT=smoke-out
mkdir -p "$OUT"
exec > >(tee -a "$OUT/walkthrough.log") 2>&1
FAILED=0
STEP_NO=0
FAILURE_NO=0
if [[ "${ARIAI_LIVE_API_TEST:-false}" == "true" ]]; then
  echo "::notice title=Smoke bootstrap::Isolated live-research path selected; the normal UI walkthrough remains covered by ordinary emulator runs."
else
  echo "::notice title=Smoke bootstrap::Full providerless UI walkthrough selected."
fi

# Keep ADB failures bounded so a wedged emulator command cannot stall the workflow indefinitely.
adb() {
  local seconds=90
  if [[ "${1:-}" == "wait-for-device" ]]; then seconds=120; fi
  local status=0
  timeout --signal=TERM --kill-after=10s "${seconds}s" adb "$@" || status=$?
  if [[ "$status" -ne 0 ]]; then
    echo "::error title=ADB command failed::adb $* exited with status $status"
  fi
  return "$status"
}

# Diagnostics are allowed to be unavailable on a wedged emulator.  Keep their
# failures visible as notices without turning an optional trace into the primary
# test failure or emitting a misleading error annotation for every probe.
adb_diagnostic() {
  local seconds=30
  local status=0
  timeout --signal=TERM --kill-after=5s "${seconds}s" adb "$@" || status=$?
  if [[ "$status" -ne 0 ]]; then
    echo "::notice title=Diagnostic command unavailable::adb $* exited with status $status" >&2
  fi
  return 0
}

step() {
  STEP_NO=$((STEP_NO + 1))
  echo "::group::[$STEP_NO] $1"
  echo "== $1"
}
end_step() { echo "::endgroup::"; }

expect_text() {
  local label="$1"
  local output
  if ! output="$(python3 .github/scripts/ui_tap.py --assert --scroll "$label" 2>&1)"; then
    echo "$output"
    local detail="${output//$'\n'/ | }"
    echo "::error title=UI assertion failed::${label}; ${detail:0:1200}"
    FAILED=1
    capture_failure "$label"
    return 1
  fi
  echo "$output"
}

expect_absent_text() {
  local label="$1"
  local output
  local status=0
  output="$(python3 .github/scripts/ui_tap.py --assert "$label" 2>&1)" || status=$?
  if [[ "$status" -eq 0 ]]; then
    echo "::error title=Unexpected UI target::$label is present"
    FAILED=1
    capture_failure "$label"
    return 1
  elif [[ "$status" -ne 1 ]]; then
    echo "$output"
    echo "::error title=UI absence check failed::$label; ui_tap.py exited with status $status"
    FAILED=1
    capture_failure "$label"
    return 1
  fi
  echo "Confirmed absent: $label"
}

tap() {
  local label="$1"
  local output
  local status=0
  if [[ "$label" == "Add to message" ]] && \
    python3 .github/scripts/ui_tap.py --assert "This provider may not support video" >/dev/null 2>&1; then
    echo "::notice title=Non-Gemini video disclosure::Verified the video compatibility warning and chose Cancel; no video will be attached."
    expect_text "Video input is supported by Gemini providers"
    expect_text "Continue"
    tap_exact "Cancel"
    # Cancel already dismisses the disclosure and returns to the composer.
    # An additional Back here exits AriAi and makes the next tap hit the launcher.
    if ! expect_absent_text "This provider may not support video"; then
      return 1
    fi
    if ! wait_for_main_activity "Choose model" 3 15; then
      echo "::error title=Video disclosure return::AriAi did not return to a stable composer after Cancel."
      FAILED=1
      capture_failure "Video disclosure return"
      return 1
    fi
  fi
  if output="$(python3 .github/scripts/ui_tap.py "$label" 2>&1)"; then
    status=0
  else
    status=$?
  fi
  if (( status != 0 )) && [[ "$label" == "Add to message" ]] && \
    [[ "$output" == *"This app can only access the photos you select"* || "$output" == *"No photos yet"* || "$output" == *"Photos | Albums"* ]]; then
    echo "::warning title=External picker recovery::The Photo Picker resurfaced before the attachment sheet; closing the stale activity and retrying."
    if dismiss_external_picker "Choose model"; then
      if output="$(python3 .github/scripts/ui_tap.py "$label" 2>&1)"; then
        status=0
      else
        status=$?
      fi
    fi
  fi
  if (( status != 0 )) && [[ "$label" == "Add to message" ]]; then
    local activity
    activity="$(adb shell dumpsys activity activities 2>/dev/null | grep -m1 'topResumedActivity=' || true)"
    if [[ "$activity" == *NexusLauncherActivity* ]]; then
      echo "::warning title=AriAi foreground recovery::The launcher covered AriAi before the attachment action; bringing the app back and retrying."
      if adb shell am start -W --activity-clear-top --activity-single-top -n "$PKG/.MainActivity" \
        | tee -a "$OUT/relaunch-before-attachment.txt"; then
        if wait_for_main_activity "Choose model" 8 25; then
          if output="$(python3 .github/scripts/ui_tap.py "$label" 2>&1)"; then
            status=0
          else
            status=$?
          fi
        fi
      fi
    fi
  fi
  if (( status != 0 )); then
    echo "$output"
    local detail="${output//$'\n'/ | }"
    echo "::error title=UI target missing::${label}; ${detail:0:1200}"
    FAILED=1
    capture_failure "$label"
    return 1
  fi
  echo "$output"
  sleep 0.8
}

tap_last() {
  local label="$1"
  local output
  if ! output="$(python3 .github/scripts/ui_tap.py --last "$label" 2>&1)"; then
    echo "$output"
    local detail="${output//$'\n'/ | }"
    echo "::error title=Last UI target missing::${label}; ${detail:0:1200}"
    FAILED=1
    capture_failure "$label"
    return 1
  fi
  echo "$output"
  sleep 0.8
}

tap_exact() {
  local label="$1"
  local output
  if ! output="$(python3 .github/scripts/ui_tap.py --exact "$label" 2>&1)"; then
    echo "$output"
    local detail="${output//$'\n'/ | }"
    echo "::error title=Exact UI target missing::${label}; ${detail:0:1200}"
    FAILED=1
    capture_failure "$label"
    return 1
  fi
  echo "$output"
  sleep 0.8
}

tap_scroll() {
  local label="$1"
  if ! python3 .github/scripts/ui_tap.py --scroll "$label"; then
    echo "::error title=UI target missing::$label"
    FAILED=1
    capture_failure "$label"
    return 1
  fi
  sleep 0.8
}

tap_scroll_up() {
  local label="$1"
  if ! python3 .github/scripts/ui_tap.py --scroll-up "$label"; then
    echo "::error title=UI target missing::$label"
    FAILED=1
    capture_failure "$label"
    return 1
  fi
  sleep 0.8
}

back() {
  adb shell input keyevent KEYCODE_BACK >/dev/null
  sleep 1
}

stop_photo_picker() {
  # Android 14+ runs the picker in its own package; older images also use the MediaProvider module.
  adb shell am force-stop com.google.android.photopicker >/dev/null 2>&1 || true
  adb shell am force-stop com.google.android.providers.media.module >/dev/null 2>&1 || true
}

wait_for_main_activity() {
  local expected_label="${1:-Choose model}"
  local stable_required="${2:-8}"
  local timeout_seconds="${3:-15}"
  local deadline=$((SECONDS + timeout_seconds))
  local stable_main=0
  local other_activity_polls=0
  local activity

  while (( SECONDS < deadline )); do
    activity="$(adb shell dumpsys activity activities 2>/dev/null | grep -m1 'topResumedActivity=' || true)"
    if [[ "$activity" == *"$PKG/.MainActivity"* ]]; then
      other_activity_polls=0
      stable_main=$((stable_main + 1))
      if (( stable_main >= stable_required )); then
        if python3 .github/scripts/ui_tap.py --assert "$expected_label" >/dev/null 2>&1; then
          return 0
        fi
        stable_main=0
      fi
    else
      stable_main=0
      other_activity_polls=$((other_activity_polls + 1))
      if (( other_activity_polls >= 3 )); then return 1; fi
    fi
    sleep 1
  done
  return 1
}

restart_ariai_task() {
  stop_photo_picker
  adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
  adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
  sleep 1
  adb shell am start -W --activity-new-task --activity-clear-task -n "$PKG/.MainActivity" \
    | tee -a "$OUT/return-from-external-picker.txt"
}

dismiss_external_picker() {
  local return_label="${1:-Choose model}"
  local activity
  local attempt
  # Prefer the picker's own Cancel button, then fall back to Back. The Photo Picker can
  # remain in AriAi's task after it visually returns, so stop its activity package before
  # continuing; otherwise a later external intent can uncover the stale picker screen.
  if python3 .github/scripts/ui_tap.py --exact "Cancel" >/dev/null 2>&1; then
    echo "::notice title=External picker cancellation::Tapped Cancel in the platform picker."
  else
    back
  fi
  sleep 1
  stop_photo_picker

  for attempt in 1 2 3 4; do
    if wait_for_main_activity "$return_label" 8 12; then
      echo "::notice title=External picker return::AriAi stayed foreground; expected screen: ${return_label}."
      return 0
    fi
    if (( attempt == 4 )); then break; fi
    activity="$(adb shell dumpsys activity activities 2>/dev/null | grep -m1 'topResumedActivity=' || true)"
    echo "::warning title=External picker recovery::Attempt ${attempt}/3; foreground is ${activity:0:300}. Restoring AriAi."
    stop_photo_picker
    adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
    sleep 1
    if ! adb shell am start -W --activity-clear-top --activity-single-top -n "$PKG/.MainActivity" \
      | tee -a "$OUT/return-from-external-picker.txt"; then
      echo "::warning title=External picker recovery::AriAi relaunch command failed on attempt ${attempt}."
    fi
    sleep 2
  done

  echo "::warning title=External picker recovery::AriAi did not retain foreground after three recovery attempts; restarting its task."
  if ! restart_ariai_task; then
    activity="$(adb shell dumpsys activity activities 2>/dev/null | grep -m1 'topResumedActivity=' || true)"
    echo "::error title=External picker return::Could not restart AriAi after the platform picker; expected '${return_label}', foreground: ${activity:0:400}."
    capture_failure "$return_label"
    return 1
  fi

  if [[ "$return_label" == "Import provider" ]]; then
    if ! wait_for_main_activity "Choose model" 8 20; then
      echo "::error title=External picker return::AriAi did not return to chat after restarting for '${return_label}'."
      capture_failure "$return_label"
      return 1
    fi
    tap "Open menu"
    tap "Providers"
    wait_for_text "Quick connect" 20
    tap "Import provider"
    wait_for_text "Paste a provider as JSON" 20
  elif ! wait_for_main_activity "$return_label" 8 20; then
    activity="$(adb shell dumpsys activity activities 2>/dev/null | grep -m1 'topResumedActivity=' || true)"
    echo "::error title=External picker return::AriAi did not regain stable foreground after a clean task restart; foreground: ${activity:0:400}."
    capture_failure "$return_label"
    return 1
  fi
}

return_to_chat_after_external() {
  local origin="$1"
  local activity
  if wait_for_main_activity "Choose model" 8 15; then
    return 0
  fi

  activity="$(adb shell dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity' || true)"
  if [[ "$activity" != *NexusLauncherActivity* && "$activity" != *"$PKG/.MainActivity"* ]]; then
    dismiss_external_picker
    if wait_for_main_activity "Choose model" 8 15; then
      return 0
    fi
  fi

  activity="$(adb shell dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity' || true)"
  if [[ "$activity" == *NexusLauncherActivity* ]]; then
    echo "::warning title=External intent return::$origin did not return directly to AriAi; reopening the app to continue the walkthrough. Foreground: ${activity:0:400}"
    adb shell am start -W -n "$PKG/.MainActivity" | tee "$OUT/relaunch-after-${origin}.txt"
  else
    echo "::warning title=External intent return::$origin left AriAi's activity unstable; restarting the app task. Foreground: ${activity:0:400}"
    if ! restart_ariai_task; then
      echo "::error title=External intent return::Could not restart AriAi after $origin."
      capture_failure "$origin"
      return 1
    fi
  fi

  if ! wait_for_main_activity "Choose model" 8 25; then
    activity="$(adb shell dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity' || true)"
    echo "::error title=External intent return::AriAi did not regain stable foreground after $origin; foreground: ${activity:0:400}."
    capture_failure "$origin"
    return 1
  fi
}

hide_keyboard() {
  local input_method_state
  input_method_state="$(adb shell dumpsys input_method 2>/dev/null || true)"
  if grep -Eiq 'mInputShown=true|mIsInputViewShown=true' <<< "$input_method_state"; then
    adb shell input keyevent KEYCODE_BACK >/dev/null
    sleep 0.5
  fi
}

type_text() {
  adb shell input text "$1"
  sleep 0.4
}

shot() {
  local name="$1"
  adb_diagnostic exec-out screencap -p > "$OUT/$name.png"
  rm -f "$OUT/$name.xml"
  adb_diagnostic shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb_diagnostic pull /sdcard/ui.xml "$OUT/$name.xml" >/dev/null 2>&1
  if [ -f "$OUT/$name.xml" ]; then
    python3 .github/scripts/screen_texts.py "$OUT/$name.xml" "$name" || \
      echo "::warning title=$name::UI hierarchy could not be parsed"
  else
    echo "::warning title=$name::UI hierarchy could not be captured"
  fi
}

capture_failure() {
  local label="$1"
  local safe prefix
  FAILURE_NO=$((FAILURE_NO + 1))
  safe="$(printf '%s' "$label" | tr -cs '[:alnum:]_-' '_')"
  # A step can fail more than once (for example, repeated ANR observations).
  # Include a capture sequence so later diagnostics never overwrite the first.
  prefix="failure-$(printf '%02d' "$FAILURE_NO")-step-${STEP_NO}"
  shot "${prefix}-${safe:0:40}"
  adb_diagnostic logcat -d -b all > "$OUT/${prefix}-logcat.txt"
  adb_diagnostic logcat -d -b events -v threadtime > "$OUT/${prefix}-events.txt"
  adb_diagnostic shell dumpsys activity lastanr > "$OUT/${prefix}-lastanr.txt"
  adb_diagnostic shell dumpsys activity activities > "$OUT/${prefix}-activities.txt"
  adb_diagnostic shell dumpsys input_method > "$OUT/${prefix}-input-method.txt"
  adb_diagnostic shell ls -la /data/anr > "$OUT/${prefix}-anr-files.txt" 2>&1
  adb_diagnostic shell cat /data/anr/traces.txt > "$OUT/${prefix}-traces.txt" 2>&1
  grep -E 'Configuration=|mInputShown|mIsInputViewShown|mDecorViewVisible|mWindowVisible|mShowInputRequested|mInputStarted|mInputViewStarted|mLastImeTargetWindow|mCurRootView|contentTopInsets|visibleTopInsets|mIsFullscreen' \
    "$OUT/${prefix}-input-method.txt" | head -60 || true
  adb_diagnostic shell settings get secure show_ime_with_hard_keyboard > "$OUT/${prefix}-show-ime-with-hard-keyboard.txt"
  cat "$OUT/${prefix}-show-ime-with-hard-keyboard.txt" || true
  echo "::notice title=Failure ANR diagnostics::Events, lastanr, activities, ANR directory, and available traces are captured for $label."
  grep -E 'am_anr|am_crash|ANR in|failed to complete startup' "$OUT/${prefix}-events.txt" | tail -20 || true
  grep -E -A30 -B2 'ANR in (com.android.systemui|com.ariai.app)|am_anr.*(com.android.systemui|com.ariai.app)|FATAL EXCEPTION' "$OUT/${prefix}-logcat.txt" | head -160 || true
  grep -E 'ANR in |am_anr' "$OUT/${prefix}-logcat.txt" | tail -20 || true
  head -80 "$OUT/${prefix}-lastanr.txt" || true
  head -160 "$OUT/${prefix}-traces.txt" || true
  local relevant activity
  relevant="$(grep -E 'FATAL EXCEPTION|ANR in|am_anr|failed to complete startup' "$OUT/${prefix}-logcat.txt" | tail -25 | tr '\n' ' ' | cut -c1-1200 || true)"
  activity="$(adb_diagnostic shell dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity' | cut -c1-500 || true)"
  if [[ -n "$relevant" ]]; then echo "::error title=Failure logcat::$relevant"; fi
  if [[ -n "$activity" ]]; then echo "::error title=Foreground activity after failure::$activity"; fi
}

no_anr_dialog() {
  local status=0
  python3 .github/scripts/ui_anr.py >/dev/null 2>&1 || status=$?
  case "$status" in
    1) return 0 ;;  # Inspected successfully; no ANR dialog.
    0) return 1 ;;  # An ANR dialog is present.
    *) return 2 ;;  # Inspection failed; this is not proof of absence.
  esac
}

wait_for_text() {
  local label="$1"
  local timeout_seconds="${2:-90}"
  local deadline=$((SECONDS + timeout_seconds))
  while (( SECONDS < deadline )); do
    local anr_label=""
    local anr_status=0
    anr_label="$(python3 .github/scripts/ui_anr.py 2>/dev/null)" || anr_status=$?
    if [[ "$anr_status" -eq 0 ]]; then
      # An ANR is a test failure, including a system/launcher ANR. Preserve the
      # evidence and stop; never hide it with Wait, Back, or a hidden-dialog setting.
      capture_failure "${anr_label} during UI wait"
      echo "::error title=ANR detected::${anr_label}; failing without dismissing or retrying the dialog."
      return 1
    elif [[ "$anr_status" -eq 2 ]]; then
      echo "::warning title=UI diagnostics::Could not inspect for an ANR dialog; retrying without assuming absence."
      sleep 2
      continue
    fi

    if python3 .github/scripts/ui_tap.py --assert "$label" >/dev/null 2>&1; then
      # Require two stable observations and a successfully inspected hierarchy
      # with no ANR dialog.  A one-frame transition is not a passing assertion.
      sleep 1
      if python3 .github/scripts/ui_tap.py --assert "$label" >/dev/null 2>&1 && no_anr_dialog; then
        sleep 1
        if python3 .github/scripts/ui_tap.py --assert "$label" >/dev/null 2>&1 && no_anr_dialog; then
          echo "VISIBLE after startup wait: $label"
          return 0
        fi
      fi
    fi
    sleep 2
  done
  local detail
  detail="$(python3 .github/scripts/ui_tap.py --assert "$label" 2>&1 || true)"
  detail="${detail//$'\n'/ | }"
  echo "::error title=UI startup timeout::${label} was not visible within ${timeout_seconds}s; ${detail:0:1200}"
  capture_failure "$label"
  return 1
}

wait_for_absent_text() {
  local label="$1"
  local timeout_seconds="${2:-20}"
  local deadline=$((SECONDS + timeout_seconds))
  local stable_absent=0
  while (( SECONDS < deadline )); do
    local anr_label=""
    local anr_status=0
    anr_label="$(python3 .github/scripts/ui_anr.py 2>/dev/null)" || anr_status=$?
    if [[ "$anr_status" -eq 0 ]]; then
      capture_failure "${anr_label} during UI wait"
      echo "::error title=ANR detected::${anr_label}; failing without dismissing or retrying the dialog."
      return 1
    elif [[ "$anr_status" -ne 1 ]]; then
      echo "::warning title=UI diagnostics::Could not inspect for an ANR dialog; retrying without assuming absence."
      stable_absent=0
      sleep 2
      continue
    fi

    local status=0
    python3 .github/scripts/ui_tap.py --assert "$label" >/dev/null 2>&1 || status=$?
    if [[ "$status" -eq 1 ]]; then
      stable_absent=$((stable_absent + 1))
      if (( stable_absent >= 2 )); then
        echo "Confirmed absent after startup wait: $label"
        return 0
      fi
    else
      stable_absent=0
      if [[ "$status" -ne 0 ]]; then
        echo "::warning title=UI diagnostics::Could not inspect ${label}; retrying without assuming absence."
      fi
    fi
    sleep 1
  done
  local detail
  detail="$(python3 .github/scripts/ui_tap.py --assert "$label" 2>&1 || true)"
  detail="${detail//$'\n'/ | }"
  echo "::error title=UI absence timeout::${label} did not become absent within ${timeout_seconds}s; ${detail:0:1200}"
  capture_failure "$label"
  return 1
}

final_process_check() {
  step "Final process and crash check"
  adb logcat -d > "$OUT/logcat.txt"
  if grep -A12 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -q "$PKG"; then
    grep -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" > "$OUT/crash.txt"
    crash_detail="$(tr '\n' ' ' < "$OUT/crash.txt" | cut -c1-1500)"
    echo "::error title=Crash detected::$crash_detail"
    FAILED=1
  fi
  if ! adb shell pidof "$PKG" >/dev/null; then
    echo "::error title=App stopped::AriAi is not running at the end of the walkthrough."
    FAILED=1
  fi
  printf 'result failed=%s steps=%s\n' "$FAILED" "$STEP_NO"
  end_step
  [[ "$FAILED" -eq 0 ]]
}

echo "::notice title=Smoke bootstrap::Waiting for emulator and installing the debug APK."
adb wait-for-device
# boot_completed alone does not mean SystemUI/Keyguard/MediaProvider are idle.
# This bounded gate records its measurements and fails with diagnostics rather
# than hiding an infrastructure ANR behind a longer UI timeout.
python3 .github/scripts/emulator_ready.py --output-dir "$OUT"
display_size="$(adb shell wm size)"
display_density="$(adb shell wm density)"
printf '%s\n%s\n' "$display_size" "$display_density"
if [[ "$display_size" != *"Physical size: 540x1200"* || "$display_density" != *"Physical density: 210"* ]]; then
  echo "::error title=Emulator display configuration::Expected 540x1200 at 210 dpi; got ${display_size} / ${display_density}."
  exit 1
fi
echo "::notice title=Guest emulator diagnostics::Recording boot, CPU, memory, and /data before installing the APK."
adb shell getprop sys.boot_completed || true
adb shell getprop ro.build.version.sdk || true
adb shell sh -c 'nproc 2>/dev/null || grep -c "^processor" /proc/cpuinfo' || true
adb shell cat /proc/meminfo | grep -E '^(MemTotal|MemAvailable):' || true
adb shell df -h /data || true
adb logcat -d -b all > "$OUT/boot-logcat.txt" || true
grep -E 'ANR in|am_anr|failed to complete startup|FATAL EXCEPTION' "$OUT/boot-logcat.txt" | tail -30 || true
adb shell pm uninstall "$PKG" >/dev/null 2>&1 || true
adb logcat -c
adb install -r "$APK" | tee "$OUT/install.txt"
grep -q Success "$OUT/install.txt" || { echo "install failed"; exit 1; }
echo "::notice title=Smoke bootstrap::Debug APK installed; proceeding with the selected test path."
adb shell am force-stop "$PKG"

# Keep the one-shot API credential test isolated from the long, providerless UI walkthrough.
# The normal CI path still exercises every UI section; this branch exists only on the explicit marker.
if [[ "${ARIAI_LIVE_API_TEST:-false}" == "true" ]]; then
  step "One-shot RadoxAI GitHub research test"
  live_status=0
  ARIAI_TEST_API_KEY="$LIVE_API_KEY" bash .github/scripts/live-provider-smoke.sh || live_status=$?
  unset LIVE_API_KEY
  end_step
  if (( live_status != 0 )); then exit "$live_status"; fi
  final_process_check
  exit 0
fi

adb shell am start -W -n "$PKG/.MainActivity" | tee "$OUT/launch.txt"
wait_for_text "Choose model" 90
shot 00-app-home
# The launcher can stall after the app's first frame; verify the home screen again after capture.
wait_for_text "Choose model" 30

step "Chat home and model picker"
expect_text "AriAi"
expect_text "Send"
shot 01-chat-home
# The compact, unframed model selector is centered below the chat top bar, clear of the composer.
tap "Choose model"
wait_for_text "No models available" 30
shot 02-model-picker
back
end_step

step "Providerless chat state and rename dialog"
tap "Message AriAi"
type_text "AriAiSmoke"
hide_keyboard
expect_text "AriAi"
expect_absent_text "How can I help you?"
expect_absent_text "Add your first AI provider to start chatting"
expect_text "AriAiSmoke"
expect_absent_text "No provider configured"
shot 02a-providerless-chat
tap "More"
tap "Rename chat"
expect_text "Save"
expect_text "Cancel"
shot 04-rename-dialog
tap "Cancel"
end_step

step "Chat overflow actions"
tap "More"
expect_text "Copy conversation"
expect_text "Image chat"
expect_text "Compress history"
shot 05-chat-overflow
tap "Copy conversation"
shot 06-copy-conversation
tap "More"
tap "Image chat"
# The missing-model snackbar is transient; capture the chat state without relying on its timing.
shot 07-image-chat-without-provider
# Without a provider, compression must not make a request or alter the conversation.
tap "More"
tap "Compress history"
shot 08-compress-no-provider
end_step

step "Web search chooser and inline provider setup"
tap "Web search"
expect_text "Local Search"
expect_text "Built-in"
expect_text "Off"
expect_absent_text "Google Gemini"
tap "Built-in"
expect_text "Google Gemini"
expect_text "Anthropic Claude"
expect_absent_text "Google Search"
expect_absent_text "Brave Search"
expect_absent_text "Tavily"
expect_absent_text "Exa"
shot 09-web-search-sheet
tap "Configure Gemini web search"
expect_text "Provider API key"
expect_text "API key"
expect_text "No separate search key is needed"
shot 10-inline-gemini-search-settings
tap_scroll "Cancel"
back
end_step

step "Attachment picker and generation modes"
tap "Add to message"
expect_text "Photo"
expect_text "Camera"
expect_text "Files"
expect_text "Image"
expect_text "Video"
expect_text "Audio"
expect_text "Compress history"
expect_text "Extensions"
shot 12-attachment-sheet

# Exercise the Android photo picker, document picker and camera intent. Create a distinct smoke-owned
# document in public Downloads: /sdcard/ui.xml is only the UI Automator dump and is not necessarily
# exposed as a selectable document by DocumentsUI. No user data is accessed.
# The preceding checks leave the long attachment sheet scrolled near its bottom.
tap_scroll_up "Photo"
sleep 2
shot 13-photo-picker
dismiss_external_picker "Choose model"
wait_for_text "Choose model" 20
document_name="ariai-smoke-document.txt"
document_path="/sdcard/Download/$document_name"
cleanup_document_fixture() {
  # Also rescan after deletion so a failed run cannot leave a stale MediaStore row behind.
  adb shell rm -f "$document_path" >/dev/null 2>&1 || true
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
    -d "file://$document_path" >/dev/null 2>&1 || true
}
trap cleanup_document_fixture EXIT
printf 'AriAi smoke-owned attachment\n' > "$OUT/$document_name"
cleanup_document_fixture
if ! adb shell mkdir -p /sdcard/Download || ! adb push "$OUT/$document_name" "$document_path"; then
  echo "::error title=Document fixture failed::Could not create the smoke-owned document in public Downloads."
  FAILED=1
  capture_failure "$document_name"
  exit 1
fi
if [[ "$(adb shell cat "$document_path")" != "AriAi smoke-owned attachment" ]]; then
  echo "::error title=Document fixture failed::The pushed document content could not be verified."
  FAILED=1
  capture_failure "$document_name"
  exit 1
fi
# Downloads can list raw shared-storage files directly.  The scan is only a
# best-effort hint for Recent; the visible Downloads assertion below is the real
# fixture prerequisite and a scan failure must not abort or masquerade as UI success.
adb_diagnostic shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$document_path"
tap "Add to message"
tap "Files"
sleep 2
shot 14-document-picker
# ACTION_OPEN_DOCUMENT normally opens Recent on AOSP. Always choose Downloads explicitly so the
# assertion exercises the fixture rather than depending on a picker version's initial root.
tap_exact "Show roots"
tap_exact "Downloads"
wait_for_text "$document_name" 20
shot 14-document-downloads
tap_exact "$document_name"

# OpenMultipleDocuments may return immediately or leave the item selected behind
# an enabled Open/Select button.  Never continue with a disabled/missing button
# and call the resulting timeout a successful document attachment.
document_action=""
for attempt in 1 2 3 4 5; do
  if wait_for_main_activity "Choose model" 1 2; then
    document_action="returned"
    break
  fi
  if python3 .github/scripts/ui_tap.py --assert --exact --enabled-only "Open" >/dev/null 2>&1; then
    document_action="Open"
    break
  fi
  if python3 .github/scripts/ui_tap.py --assert --exact --enabled-only "Select" >/dev/null 2>&1; then
    document_action="Select"
    break
  fi
  sleep 1
done
shot 14-document-selected
case "$document_action" in
  returned)
    echo "Document picker returned the selected document directly."
    ;;
  Open|Select)
    tap_exact "$document_action"
    ;;
  *)
    echo "::error title=Document picker failed::The document did not return and no enabled Open/Select confirmation was visible; see 14-document-selected.xml."
    capture_failure "Document confirmation"
    exit 1
    ;;
esac
wait_for_text "Choose model" 20
expect_text "$document_name"
tap "Remove attachment"
# Compose needs a frame to remove the pending chip.  Assert both the document
# name and its remove control are gone, rather than merely closing the picker.
sleep 1
expect_absent_text "$document_name"
expect_absent_text "Remove attachment"
shot 14-document-removed
camera_handler="$(adb shell cmd package resolve-activity --brief -a android.media.action.IMAGE_CAPTURE 2>&1 | tail -n1 || true)"
if [[ -z "$camera_handler" || "$camera_handler" == *"No activity found"* ]]; then
  echo "::warning title=Camera intent unavailable::No IMAGE_CAPTURE activity is installed in this emulator; checking the Camera tile only. Resolver: ${camera_handler:0:400}"
  tap "Add to message"
  expect_text "Camera"
  shot 15-camera-unavailable
  back
  wait_for_text "Choose model" 20
else
  tap "Add to message"
  tap "Camera"
  camera_permission_choice=""
  for choice in "While using the app" "Only this time" "Allow only while using the app" "Allow"; do
    if python3 .github/scripts/ui_tap.py --assert --exact "$choice" >/dev/null 2>&1; then
      camera_permission_choice="$choice"
      break
    fi
  done
  if [[ -n "$camera_permission_choice" ]]; then
    echo "::notice title=Camera permission::Granting the camera permission for the camera-intent walkthrough."
    tap_exact "$camera_permission_choice"
  fi
  sleep 3
  shot 15-camera-intent
  return_to_chat_after_external "Camera"
fi

# With no configured provider, these modes should fail safely with an explanatory notice.
for mode in Image Video Audio; do
  tap "Add to message"
  tap_scroll "$mode"
  sleep 1
  shot "16-generate-$mode-lacking-provider"
done
end_step

step "MCP extension screen and add/remove flow"
tap "Add to message"
tap_scroll "Extensions"
wait_for_text "Model Context Protocol" 20
expect_text "No MCP servers yet"
shot 19-mcp-empty

wait_for_text "Add server" 10
tap_exact "Add server"
expect_text "Add MCP server"
shot 20-mcp-add-form
tap "Name"
type_text "ArenaSmokeServer"
tap "Server URL"
type_text "https://example.org/mcp"
tap "SSE"
shot 21-mcp-sse-selected
# Save sits below the emulator IME. Check that the keyboard is actually shown before Back,
# so a slow IME cannot turn this into a dismiss of the draggable sheet itself.
ime_state="$(adb shell dumpsys input_method)"
if grep -q 'mInputShown=true' <<<"$ime_state"; then
  echo "Hiding the visible software keyboard before saving the MCP server."
  back
else
  echo "Software keyboard already hidden; leaving the MCP form untouched."
fi
expect_text "Add MCP server"
if python3 .github/scripts/ui_tap.py --assert --exact "Save" >/dev/null 2>&1; then
  tap_exact "Save"
else
  tap_scroll "Save"
fi
expect_text "ArenaSmokeServer"
expect_text "Disabled"
shot 22-mcp-server-added
tap "Remove server"
expect_text "No MCP servers yet"
shot 23-mcp-server-removed
back
expect_text "Choose model"
end_step

step "Voice input privacy disclosure"
tap "Voice input"
if python3 .github/scripts/ui_tap.py --assert "On-device Android speech recognition transcribes your audio" >/dev/null 2>&1; then
  echo "::notice title=Voice disclosure mode::Android reported on-device speech recognition; verifying the local-processing disclosure."
elif python3 .github/scripts/ui_tap.py --assert "The Android speech-recognition service receives your audio" >/dev/null 2>&1; then
  echo "::notice title=Voice disclosure mode::Android reported remote-capable speech recognition; verifying the service-processing disclosure."
else
  expect_text "On-device Android speech recognition transcribes your audio"
fi
expect_text "The transcript is added to your message"
expect_text "Continue"
expect_text "Cancel"
shot 24-voice-input-disclosure
# Cancel without granting microphone permission or starting the recognizer.
tap "Cancel"
expect_text "Choose model"
end_step

step "Navigation drawer and provider screens"
tap "Open menu"
expect_text "Search conversations"
expect_text "Agents & prompts"
expect_text "Search"
expect_text "MCP"
expect_text "Providers"
expect_text "Settings"
expect_text "About"
expect_text "Workspace"
shot 25-navigation-drawer
tap "Workspace"
expect_text "No project files yet."
expect_text "Console"
tap "Generate with AriAi"
expect_text "Generate code"
expect_text "Uses the selected default AI provider and model."
tap "Describe what to build or change"
type_text "Create a small static HTML page"
hide_keyboard
tap "Generate"
wait_for_text "No provider configured" 15
shot 25-workspace-generate-without-provider
expect_text "Cancel"
tap "Cancel"
shot 25-workspace-empty
back
expect_text "Choose model"
tap "Open menu"
tap "About"
expect_text "About AriAi"
expect_text "Version"
expect_text "Close"
shot 25-drawer-about
tap "Close"

tap "Open menu"
tap "Search conversations"
type_text "no-match-arena-smoke"
hide_keyboard
expect_text "No matches"
shot 25-drawer-search-no-matches
tap "MCP"
expect_text "Model Context Protocol"
shot 25-mcp-from-drawer
back
tap "Open menu"
tap "Providers"
expect_text "Providers"
expect_text "Quick connect"
expect_text "OpenAI"
expect_absent_text "No providers yet"
shot 26-providers-empty

tap "Import provider"
expect_text "Import provider"
expect_text "Paste a provider as JSON"
expect_text "Scan provider QR from gallery"
shot 27-import-provider-dialog
tap "Scan provider QR from gallery"
sleep 2
shot 27-provider-qr-gallery-picker
dismiss_external_picker "Import provider"
expect_text "Import provider"
tap "Cancel"

# Exercise each Quick connect preset without saving a provider or transmitting credentials.
# The selected preset opens a modal form, so return to the list before choosing the next one.
for provider in OpenAI Anthropic Ollama Custom Gemini; do
  tap_scroll "$provider"
  expect_text "Add provider"
  expect_text "Configuration"
  expect_text "Base URL"
  expect_text "API key"
  if [[ "$provider" == "Gemini" ]]; then
    # Use the field's unique accessibility label rather than the same-labeled Authentication chip.
    # The action bar leaves after Compose receives the IME inset; require stable inspected absences
    # rather than sampling one transition frame on a slow emulator.
    tap_exact "Provider API key"
    wait_for_absent_text "Save" 20
    wait_for_absent_text "Test" 20
    shot 29-gemini-form-with-keyboard
    # Keep the editor open; the Models tab removes the focused connection field without sending Back.
    shot 30-provider-presets
  else
    tap "Back"
  fi
done

tap "Models"
expect_text "No models yet"
shot 31-provider-models-empty
tap_scroll "Add model"
wait_for_text "Model ID" 10
wait_for_text "Built-in Tools" 10
shot 32-add-model-basic
tap "Model ID"
type_text "smoke-model"
# Switching tabs removes the focused field without sending Back, which can dismiss the nested sheet.
tap "Built-in Tools"
wait_for_text "Google Search grounding" 10
wait_for_text "URL context" 10
shot 33-add-model-built-in-tools
tap "Search"
tap "URL context"
tap "Advanced"
expect_text "Extra headers for this model only"
shot 34-add-model-advanced
tap "Basic"
tap_exact "Add"
wait_for_text "Configuration" 20
expect_text "smoke-model"
shot 35-unsaved-model-added

tap_exact "Advanced Settings"
wait_for_text "Advanced" 10
tap_exact "Advanced"
expect_text "Custom headers"
shot 36-provider-advanced
# Add a blank header row to check that editor, without saving the provider.
tap_scroll "Add header"
expect_text "Header"
expect_text "Value"
shot 37-provider-header-editor
expect_text "Custom body (JSON)"
back
expect_text "Providers"
expect_absent_text "No providers yet"
# Also verify the direct + route to the provider editor.
tap "Add provider"
expect_text "Add provider"
expect_text "Save"
shot 38-add-provider-direct
# The provider editor now presents connection checking as the labeled Test action.
tap_exact "Test"
wait_for_text "No API key entered" 10
expect_text "Close"
shot 38a-provider-connection-dialog
tap "Close"
back
back
expect_text "Choose model"
end_step

step "Search tool and service settings for Gemini and Anthropic"
tap "Open menu"
tap "Search"
expect_text "Ask AriAi with web search"
expect_text "Choose a chat model before searching."
expect_text "Configure search"
shot 39-search-tool

tap "Configure search"
expect_text "Search service"
expect_text "Built-in web search"
expect_text "Google Gemini"
expect_text "Anthropic Claude"
expect_absent_text "Google Search"
expect_absent_text "Brave Search"
expect_absent_text "Tavily"
expect_absent_text "Exa"
shot 39-search-service

tap "Configure Anthropic web search"
expect_text "Provider API key"
expect_text "No separate search key is needed"
shot 40-inline-anthropic-search-settings
tap "Cancel"
back
back
expect_text "Choose model"
end_step

step "Settings, appearance, preferences, and default model"
tap "Open menu"
tap "Settings"
expect_text "General"
shot 42-settings

tap "Preferences"
expect_text "Appearance"
tap_scroll "Dark"
shot 43-settings-dark-theme
tap_scroll "System"
shot 44-settings-system-theme

expect_text "Stream replies"
expect_text "Default thinking depth"
shot 47-preferences
# Verify preference chips respond, then restore the defaults for this test run.
tap_scroll "High"
shot 48-preferences-high-reasoning
tap_scroll "Off"
tap_scroll "Large"
shot 49-preferences-large-text
tap "Medium"
expect_text "Preview: the quick brown fox"
back

tap "Preferences"
expect_text "Language"
tap_scroll "Persian"
expect_text "زبان"
shot 45-settings-persian-rtl
# Toggle back to English so the remaining test selectors are stable.
tap_scroll "انگلیسی"
expect_text "Preferences"
shot 46-preferences-english
back

tap_scroll "Default model"
expect_text "New chats start with this model"
expect_text "No models yet"
shot 50-default-model-empty
back

tap_scroll "Search service"
tap "Search service"
expect_text "Built-in web search"
expect_text "Google Gemini"
expect_text "Anthropic Claude"
expect_absent_text "Local Search"
shot 51-search-service-from-settings
back

tap_scroll "MCP servers"
expect_text "Model Context Protocol"
shot 52-mcp-from-settings
back
end_step

step "Storage, export chooser, guarded delete dialog, and About"
tap_scroll "Data & storage"
expect_text "Stored locally on this device"
shot 53-storage

tap_scroll "Export chat list"
sleep 2
shot 54-export-share-sheet
back
# Open the destructive confirmation, capture it, and cancel; no chat data is deleted.
if python3 .github/scripts/ui_tap.py --scroll "Delete all chats"; then
  sleep 0.8
  if python3 .github/scripts/ui_tap.py --assert "Delete all chats?"; then
    shot 53-delete-chats-confirmation
    tap "Cancel"
  else
    echo "::notice title=Storage test::Delete confirmation was unavailable (there were no chats to delete)."
  fi
else
  echo "::notice title=Storage test::Delete all chats was not available on this screen."
fi

back
expect_text "About AriAi"
tap_exact "About AriAi"
wait_for_text "About AriAi" 8
expect_text "Version"
shot 54-settings-about
back
back
expect_text "Choose model"

# Start a clean conversation after the intentional missing-provider error at the beginning.
tap "Open menu"
tap "New chat"
expect_text "AriAi"
shot 56-new-chat-from-drawer
end_step

unset LIVE_API_KEY
echo "Live provider test skipped (no one-shot commit-message opt-in)."
final_process_check
