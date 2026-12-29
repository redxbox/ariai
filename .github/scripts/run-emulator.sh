#!/usr/bin/env bash
# Launch the CI emulator without ReactiveCircus' unconditional post-boot MENU key.
#
# Upstream revision a421e43855164a8197daf9d8d40fe71c6996bb0d sends
# `adb shell input keyevent 82` as soon as sys.boot_completed=1. In the observed
# API 36 run, Quickstep reported a no-focused-window input ANR while that command
# was running, before the test script started. This runner preserves the SDK/AVD
# and test configuration but sends no synthetic input during launch. Keyguard,
# launcher focus, load, and ANR checks remain mandatory in emulator_ready.py.
set -Eeuo pipefail

WORKSPACE="${GITHUB_WORKSPACE:-$PWD}"
cd "$WORKSPACE"

SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
API_LEVEL="${ARIAI_API_LEVEL:?ARIAI_API_LEVEL is required}"
ARCH="${ARIAI_ARCH:-x86_64}"
TARGET="${ARIAI_TARGET:-default}"
PROFILE="${ARIAI_PROFILE:-}"
AVD_NAME="${ARIAI_AVD_NAME:-test}"
CORES="${ARIAI_CORES:-2}"
RAM_SIZE="${ARIAI_RAM_SIZE:-2560M}"
# The upstream default is empty; pixel_6 already supplies the required 6 GiB
# partition. Appending another value would make configure-emulator.sh fail its
# duplicate-key assertion, so do not invent a second disk-size default here.
DISK_SIZE="${ARIAI_DISK_SIZE:-}"
BUILD_TOOLS="${ARIAI_BUILD_TOOLS:-37.0.0}"
PORT="${ARIAI_PORT:-5554}"
BOOT_TIMEOUT="${ARIAI_BOOT_TIMEOUT:-600}"
FORCE_AVD_CREATION="${ARIAI_FORCE_AVD_CREATION:-true}"
EMULATOR_OPTIONS="${ARIAI_EMULATOR_OPTIONS:--no-snapshot -no-window -gpu swiftshader_indirect -noaudio -no-boot-anim}"
PRE_LAUNCH_SCRIPT="${ARIAI_PRE_LAUNCH_SCRIPT:-}"
TEST_SCRIPT="${ARIAI_TEST_SCRIPT:?ARIAI_TEST_SCRIPT is required}"
DISABLE_ANIMATIONS="${ARIAI_DISABLE_ANIMATIONS:-true}"
DISABLE_SPELLCHECKER="${ARIAI_DISABLE_SPELLCHECKER:-false}"
EMULATOR_LOG="${ARIAI_EMULATOR_LOG:-$WORKSPACE/emulator-launch.log}"
IMAGE="system-images;android-${API_LEVEL};${TARGET};${ARCH}"

export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
export ANDROID_SERIAL="emulator-${PORT}"
export EMULATOR_PORT="$PORT"
EMULATOR_PID=""

log() {
  printf '[emulator-runner] %s\n' "$*"
}

cleanup() {
  local status=$?
  trap - EXIT
  set +e
  if [[ -n "$EMULATOR_PID" ]]; then
    timeout --signal=TERM --kill-after=5s 15s adb -s "$ANDROID_SERIAL" emu kill >/dev/null 2>&1
    for _ in {1..20}; do
      kill -0 "$EMULATOR_PID" 2>/dev/null || break
      sleep 1
    done
    kill -KILL "$EMULATOR_PID" 2>/dev/null
    wait "$EMULATOR_PID" 2>/dev/null
  fi
  if [[ -s "$EMULATOR_LOG" ]]; then
    log "Last emulator output:"
    tail -n 80 "$EMULATOR_LOG"
  fi
  exit "$status"
}
trap cleanup EXIT

adb_cmd() {
  local seconds="${ADB_TIMEOUT:-30}"
  timeout --signal=TERM --kill-after=5s "${seconds}s" \
    adb -s "$ANDROID_SERIAL" "$@"
}

ensure_sdk_tools() {
  # ubuntu-latest already provides the Android SDK command-line tools, as the
  # reviewed upstream action also assumes. Do not add an unverified download or
  # replace the hosted toolchain with a different revision.
  export PATH="$SDK_ROOT/platform-tools:$SDK_ROOT/cmdline-tools/latest/bin:$PATH"
  local tool
  for tool in sdkmanager avdmanager adb; do
    if ! command -v "$tool" >/dev/null 2>&1; then
      log "Required Android SDK tool is unavailable on PATH: $tool"
      return 1
    fi
  done
}

accept_sdk_licenses() {
  local status=0
  # `yes` commonly exits via SIGPIPE after sdkmanager has accepted all licenses;
  # preserve sdkmanager's status rather than the writer's status.
  set +e
  yes | sdkmanager --licenses >/dev/null
  status=${PIPESTATUS[1]}
  set -e
  return "$status"
}

install_sdk() {
  log "Installing SDK packages for $IMAGE."
  accept_sdk_licenses
  sdkmanager --install "build-tools;${BUILD_TOOLS}" platform-tools "platforms;android-${API_LEVEL}"
  sdkmanager --install emulator --channel=0
  sdkmanager --install "$IMAGE" --channel=0
}

create_avd() {
  local config="$ANDROID_AVD_HOME/$AVD_NAME.avd/config.ini"
  mkdir -p "$ANDROID_AVD_HOME"
  if [[ "$FORCE_AVD_CREATION" == 'true' || ! -f "$config" ]]; then
    local args=(create avd)
    if [[ "$FORCE_AVD_CREATION" == 'true' ]]; then
      args+=(--force)
    fi
    args+=(-n "$AVD_NAME" --package "$IMAGE")
    if [[ -n "$PROFILE" ]]; then
      args+=(--device "$PROFILE")
    fi
    log "Creating AVD $AVD_NAME from $IMAGE."
    avdmanager "${args[@]}" <<< 'no'
  else
    log "Using existing AVD $AVD_NAME."
  fi
  if [[ ! -f "$config" ]]; then
    log "AVD configuration was not created: $config"
    return 1
  fi
  if [[ -n "$CORES" ]]; then
    printf 'hw.cpu.ncore=%s\n' "$CORES" >> "$config"
  fi
  if [[ -n "$RAM_SIZE" ]]; then
    printf 'hw.ramSize=%s\n' "$RAM_SIZE" >> "$config"
  fi
  if [[ -n "$DISK_SIZE" ]]; then
    printf 'disk.dataPartition.size=%s\n' "$DISK_SIZE" >> "$config"
  fi
  if [[ -n "$PRE_LAUNCH_SCRIPT" ]]; then
    log "Running pre-launch configuration: $PRE_LAUNCH_SCRIPT"
    sh -c "$PRE_LAUNCH_SCRIPT"
  fi
}

wait_for_boot() {
  local deadline=$((SECONDS + BOOT_TIMEOUT))
  local value=''
  log "Waiting up to ${BOOT_TIMEOUT}s for sys.boot_completed; no synthetic keyevent will be sent."
  while (( SECONDS < deadline )); do
    if ! kill -0 "$EMULATOR_PID" 2>/dev/null; then
      log "Emulator process exited before boot completed."
      return 1
    fi
    value="$(timeout --signal=TERM --kill-after=2s 10s \
      adb -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null || true)"
    if [[ "$value" == '1' ]]; then
      log 'sys.boot_completed=1; entering the unchanged test readiness gate.'
      return 0
    fi
    sleep 2
  done
  log "Timed out waiting for sys.boot_completed after ${BOOT_TIMEOUT}s."
  return 1
}

apply_runtime_settings() {
  # These are binder/settings calls, not synthetic input events. The readiness
  # script still performs its own boot, keyguard, launcher-focus, load and ANR
  # checks afterward.
  # Pixel profiles can attach a host keyboard, which makes Android suppress the
  # soft input view by default. These UI tests explicitly exercise soft-IME layout.
  adb_cmd shell settings put secure show_ime_with_hard_keyboard 1
  if [[ "$DISABLE_ANIMATIONS" == 'true' ]]; then
    adb_cmd shell settings put global window_animation_scale 0.0
    adb_cmd shell settings put global transition_animation_scale 0.0
    adb_cmd shell settings put global animator_duration_scale 0.0
  fi
  if [[ "$DISABLE_SPELLCHECKER" == 'true' ]]; then
    adb_cmd shell settings put secure spell_checker_enabled 0
  fi
}

ensure_sdk_tools
install_sdk
create_avd

read -r -a options <<< "$EMULATOR_OPTIONS"
if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
  options+=(-accel off)
fi
: > "$EMULATOR_LOG"
log "Launching $AVD_NAME on port $PORT with: ${options[*]}"
"$SDK_ROOT/emulator/emulator" -port "$PORT" -avd "$AVD_NAME" \
  "${options[@]}" >> "$EMULATOR_LOG" 2>&1 &
EMULATOR_PID=$!

wait_for_boot
apply_runtime_settings

log "Running test script: $TEST_SCRIPT"
status=0
sh -c "$TEST_SCRIPT" || status=$?
exit "$status"
