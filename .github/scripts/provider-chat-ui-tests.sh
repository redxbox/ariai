#!/usr/bin/env bash
# Invoked as one line by android-emulator-runner; keep Gradle output available as a CI artifact.
set -euo pipefail

LOG="${GITHUB_WORKSPACE:-$PWD}/instrumentation.log"
exec > >(tee -a "$LOG") 2>&1

echo "Starting connected UI tests at $(date -Is)"
echo "Working directory: $PWD"
adb devices -l || true
echo "Guest emulator diagnostics: boot, CPU, memory, and /data"
adb shell getprop sys.boot_completed || true
adb shell getprop ro.build.version.sdk || true
adb shell sh -c 'nproc 2>/dev/null || grep -c "^processor" /proc/cpuinfo' || true
adb shell grep -E '^(MemTotal|MemAvailable):' /proc/meminfo || true
adb shell df -h /data || true
adb logcat -d -b all > provider-boot-logcat.txt || true
./gradlew --no-daemon :app:connectedDebugAndroidTest --stacktrace
