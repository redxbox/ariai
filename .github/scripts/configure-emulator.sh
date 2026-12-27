#!/usr/bin/env bash
# Runs as one pre-emulator-launch-script line; the action executes each hook line in a new shell.
set -euo pipefail

config="${ANDROID_AVD_HOME:?ANDROID_AVD_HOME is required}/test.avd/config.ini"

echo "Host storage before emulator launch:"
df -h "$ANDROID_AVD_HOME"
echo "Host logical CPUs: $(nproc)"
free -h

# The action appends its inputs to the profile config. Replace those resource
# and display keys so the file has one unambiguous value for each setting before launch.
# The hosted runner exposes 2 CPUs and 8 GiB; do not overcommit either resource.
# Render 75% of the Pixel 6 pixels while preserving its dp dimensions (810/315 == 1080/420).
# The matching -skin 810x1800 option is supplied by the workflow.
sed -i -E '/^[[:space:]]*(hw\.cpu\.ncore|hw\.ramSize|hw\.lcd\.(width|height|density))[[:space:]]*=/d' "$config"
printf 'hw.cpu.ncore=2\nhw.ramSize=2560M\nhw.lcd.width=810\nhw.lcd.height=1800\nhw.lcd.density=315\n' >> "$config"

echo "Effective AVD config before emulator launch:"
grep -E '^(hw\.cpu\.ncore|hw\.ramSize|hw\.lcd\.(width|height|density)|disk\.dataPartition\.size)=' "$config" || true

# Fail before launch if the action/profile produced duplicate or unexpected values.
test "$(grep -Fxc 'hw.cpu.ncore=2' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*hw\.cpu\.ncore[[:space:]]*=' "$config" || true)" -eq 1
test "$(grep -Fxc 'hw.ramSize=2560M' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*hw\.ramSize[[:space:]]*=' "$config" || true)" -eq 1
test "$(grep -Fxc 'hw.lcd.width=810' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*hw\.lcd\.width[[:space:]]*=' "$config" || true)" -eq 1
test "$(grep -Fxc 'hw.lcd.height=1800' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*hw\.lcd\.height[[:space:]]*=' "$config" || true)" -eq 1
test "$(grep -Fxc 'hw.lcd.density=315' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*hw\.lcd\.density[[:space:]]*=' "$config" || true)" -eq 1
test "$(grep -Fxc 'disk.dataPartition.size=6G' "$config" || true)" -eq 1
test "$(grep -cE '^[[:space:]]*disk\.dataPartition\.size[[:space:]]*=' "$config" || true)" -eq 1
