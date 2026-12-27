#!/usr/bin/env bash
# Runs as one pre-emulator-launch-script line; the action executes each hook line in a new shell.
set -euo pipefail

config="${ANDROID_AVD_HOME:?ANDROID_AVD_HOME is required}/test.avd/config.ini"

echo "Host storage before emulator launch:"
df -h "$ANDROID_AVD_HOME"
echo "Host logical CPUs: $(nproc)"
free -h

# The action appends its inputs to the profile config. Replace those resource
# keys so the file has one unambiguous value for each setting before launch.
# The hosted runner exposes 2 CPUs and 8 GiB; do not overcommit either resource.
sed -i -E '/^[[:space:]]*(hw\.cpu\.ncore|hw\.ramSize)[[:space:]]*=/d' "$config"
printf 'hw.cpu.ncore=2\nhw.ramSize=2560M\n' >> "$config"

echo "Effective AVD config before emulator launch:"
grep -E '^(hw\.cpu\.ncore|hw\.ramSize|disk\.dataPartition\.size)=' "$config" || true

# Fail before launch if the action/profile produced duplicate or unexpected values.
test "$(grep -Fxc 'hw.cpu.ncore=2' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*hw\.cpu\.ncore[[:space:]]*=' "$config" || true)" -eq 1
test "$(grep -Fxc 'hw.ramSize=2560M' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*hw\.ramSize[[:space:]]*=' "$config" || true)" -eq 1
test "$(grep -Fxc 'disk.dataPartition.size=6G' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*disk\.dataPartition\.size[[:space:]]*=' "$config" || true)" -eq 1
