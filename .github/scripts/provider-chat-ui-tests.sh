#!/usr/bin/env bash
# Invoked as one line by the local emulator runner; keep Gradle output available as a CI artifact.
set -euo pipefail

LOG="${GITHUB_WORKSPACE:-$PWD}/instrumentation.log"
exec > >(tee -a "$LOG") 2>&1

echo "Starting connected UI tests at $(date -Is)"
echo "Working directory: $PWD"
adb devices -l || true
# Use the same measured startup gate as the walkthrough; do not rely on
# Gradle startup time as an accidental emulator warm-up delay.
python3 .github/scripts/emulator_ready.py --output-dir provider-ready-out
display_size="$(adb shell wm size)"
display_density="$(adb shell wm density)"
printf '%s\n%s\n' "$display_size" "$display_density"
if [[ "$display_size" != *"Physical size: 540x1200"* || "$display_density" != *"Physical density: 210"* ]]; then
  echo "::error title=Emulator display configuration::Expected 540x1200 at 210 dpi; got ${display_size} / ${display_density}."
  exit 1
fi
echo "Guest emulator diagnostics: boot, CPU, memory, and /data"
adb shell getprop sys.boot_completed || true
adb shell getprop ro.build.version.sdk || true
adb shell sh -c 'nproc 2>/dev/null || grep -c "^processor" /proc/cpuinfo' || true
adb shell cat /proc/meminfo | grep -E '^(MemTotal|MemAvailable):' || true
adb shell df -h /data || true
adb logcat -d -b all > provider-boot-logcat.txt || true
status=0
./gradlew --no-daemon --max-workers=2 -PariaiEmulator -Dorg.gradle.jvmargs=-Xmx2g :app:connectedDebugAndroidTest --stacktrace || status=$?
if (( status != 0 )); then
  echo "Input-method state after the UI test failure:"
  adb shell dumpsys input_method 2>/dev/null | \
    grep -E 'Configuration=|mInputShown|mIsInputViewShown|mDecorViewVisible|mWindowVisible|mShowInputRequested|mInputStarted|mInputViewStarted|contentTopInsets|visibleTopInsets|mIsFullscreen' | \
    head -80 || true
  printf 'show_ime_with_hard_keyboard='
  adb shell settings get secure show_ime_with_hard_keyboard || true
fi
exit "$status"
