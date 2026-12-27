#!/usr/bin/env python3
"""Wait for an emulator to become quiet before installing or driving an app.

``sys.boot_completed=1`` is necessary but not sufficient: SystemUI, Keyguard and
MediaProvider can still be starting while the host is already running adb commands.
This helper uses bounded, observable checks instead of a fixed sleep.  It never
dismisses an ANR dialog and never treats an inspection error as a healthy result.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import re
import subprocess
import sys
import time
from typing import Callable

from ui_anr import find_anr_label


@dataclass
class CommandResult:
    returncode: int
    stdout: str = ""
    stderr: str = ""
    timed_out: bool = False

    @property
    def ok(self) -> bool:
        return self.returncode == 0 and not self.timed_out

    def detail(self) -> str:
        text = (self.stderr or self.stdout).strip()
        if self.timed_out:
            return f"timed out{': ' + text if text else ''}"
        return text or f"exit status {self.returncode}"


class Adb:
    """Small injectable adb wrapper; every command has its own timeout."""

    def __init__(self, binary: str = "adb") -> None:
        self.binary = binary

    def run(self, *args: str, timeout: float = 20) -> CommandResult:
        try:
            result = subprocess.run(
                [self.binary, *args],
                capture_output=True,
                text=True,
                timeout=timeout,
                check=False,
            )
            return CommandResult(result.returncode, result.stdout, result.stderr)
        except subprocess.TimeoutExpired as error:
            return CommandResult(
                124,
                _text(error.stdout),
                _text(error.stderr),
                timed_out=True,
            )
        except OSError as error:
            return CommandResult(127, stderr=str(error))


def _text(value: str | bytes | None) -> str:
    if value is None:
        return ""
    return value.decode(errors="replace") if isinstance(value, bytes) else value


class ReadinessError(RuntimeError):
    pass


class EmulatorReadiness:
    """Bounded readiness check with injectable clock/adb for deterministic tests."""

    SYSTEM_ANR_MARKERS = (
        "com.android.systemui",
        "com.android.phone",
        "com.android.launcher",
        "nexuslauncher",
        "com.android.process.media",
        "com.android.providers.media",
    )

    def __init__(
        self,
        adb: Adb,
        output_dir: Path,
        *,
        timeout_seconds: float = 240,
        poll_interval: float = 3,
        stable_samples: int = 3,
        load_factor: float = 2.0,
        sleep: Callable[[float], None] = time.sleep,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self.adb = adb
        self.output_dir = output_dir
        self.timeout_seconds = timeout_seconds
        self.poll_interval = poll_interval
        self.stable_samples = stable_samples
        self.load_factor = load_factor
        self.sleep = sleep
        self.clock = clock
        self.deadline = 0.0
        self.stage = "initialization"
        self.last_load = "not sampled"
        self.samples: list[str] = []
        self.started_epoch: int | None = None
        self.diagnostics_captured = False

    def log(self, message: str) -> None:
        print(message, flush=True)

    def remaining(self) -> float:
        return self.deadline - self.clock()

    def pause(self) -> None:
        remaining = self.remaining()
        if remaining <= 0:
            raise ReadinessError(
                f"Timed out while {self.stage}; last load sample: {self.last_load}"
            )
        self.sleep(min(self.poll_interval, remaining))

    def device_epoch(self) -> int | None:
        result = self.adb.run("shell", "date", "+%s", timeout=10)
        if not result.ok:
            self.log(f"Readiness diagnostic: device clock unavailable: {result.detail()}")
            return None
        try:
            return int(result.stdout.strip())
        except ValueError:
            self.log("Readiness diagnostic: device clock returned a non-integer value")
            return None

    def wait_for_boot(self) -> None:
        self.stage = "waiting for sys.boot_completed=1"
        while self.remaining() > 0:
            result = self.adb.run("shell", "getprop", "sys.boot_completed", timeout=10)
            if result.ok and result.stdout.strip() == "1":
                self.log("Readiness: sys.boot_completed=1")
                return
            self.pause()
        raise ReadinessError("sys.boot_completed did not become 1 before the readiness deadline")

    def dismiss_keyguard(self) -> None:
        result = self.adb.run("shell", "wm", "dismiss-keyguard", timeout=15)
        if result.ok:
            self.log("Readiness: requested keyguard dismissal")
        else:
            # Some images return an error when no keyguard is present.  The
            # subsequent state check, rather than this command alone, decides.
            self.log(f"Readiness warning: keyguard dismissal returned: {result.detail()}")

    def keyguard_state(self) -> bool | None:
        result = self.adb.run("shell", "dumpsys", "window", "policy", timeout=15)
        if not result.ok:
            raise ReadinessError(f"Could not inspect keyguard state: {result.detail()}")
        output = result.stdout
        true_patterns = (
            r"mShowingLockscreen\s*=\s*true",
            r"mDreamingLockscreen\s*=\s*true",
            r"isStatusBarKeyguardShowing\s*=\s*true",
            r"mIsStatusBarKeyguardShowing\s*=\s*true",
        )
        false_patterns = (
            r"mShowingLockscreen\s*=\s*false",
            r"mDreamingLockscreen\s*=\s*false",
            r"isStatusBarKeyguardShowing\s*=\s*false",
            r"mIsStatusBarKeyguardShowing\s*=\s*false",
        )
        if any(re.search(pattern, output) for pattern in true_patterns):
            return True
        if any(re.search(pattern, output) for pattern in false_patterns):
            return False
        return None

    def wait_for_keyguard(self) -> None:
        self.stage = "waiting for keyguard to clear"
        while self.remaining() > 0:
            state = self.keyguard_state()
            if state is False:
                self.log("Readiness: keyguard is not showing")
                return
            if state is None:
                # Dump formats differ between AOSP releases.  Do not invent a
                # failure from an unknown format; the final UI/ANR checks and
                # the unchanged Choose model assertion remain mandatory.
                self.log("Readiness warning: keyguard state was not exposed in a recognized format")
                return
            self.log("Readiness: keyguard is still showing; requesting dismissal again")
            self.dismiss_keyguard()
            self.pause()
        raise ReadinessError("Keyguard remained visible before the readiness deadline")

    def wait_for_broadcast_idle(self) -> None:
        self.stage = "waiting for broadcast queues to become idle"
        if self.remaining() <= 0:
            raise ReadinessError("No time remained for broadcast-idle check")
        result = self.adb.run(
            "shell",
            "am",
            "wait-for-broadcast-idle",
            timeout=min(45, max(1, self.remaining())),
        )
        if not result.ok:
            raise ReadinessError(f"am wait-for-broadcast-idle failed: {result.detail()}")
        self.log("Readiness: broadcast queues are idle")

    def cpu_count(self) -> int:
        result = self.adb.run(
            "shell",
            "sh",
            "-c",
            "nproc 2>/dev/null || grep -c '^processor' /proc/cpuinfo",
            timeout=10,
        )
        match = re.search(r"\d+", result.stdout) if result.ok else None
        if match is None or int(match.group(0)) < 1:
            raise ReadinessError(f"Could not determine guest CPU count: {result.detail()}")
        return int(match.group(0))

    def read_loadavg(self) -> tuple[float, float, float] | None:
        result = self.adb.run("shell", "cat", "/proc/loadavg", timeout=10)
        if not result.ok:
            return None
        fields = result.stdout.split()
        if len(fields) < 3:
            return None
        try:
            return tuple(float(value) for value in fields[:3])
        except ValueError:
            return None

    def raise_for_new_system_anr(self, *, required: bool = False) -> None:
        if self.started_epoch is None:
            if required:
                raise ReadinessError("Cannot establish a device-clock baseline for ANR inspection")
            return
        result = self.adb.run(
            # A numeric ``-t 120`` means the last 120 lines, not 120 seconds;
            # a busy boot can push an ANR out of that tail before the first poll.
            # Use an explicit device-time window instead.  Naming the base format
            # as well as the epoch modifier also avoids ANDROID_PRINTF_LOG changes.
            "logcat", "-d", "-b", "events",
            "-v", "threadtime", "-v", "epoch",
            "-T", f"{self.started_epoch}.000",
            "am_anr:I", "*:S",
            timeout=20,
        )
        if not result.ok:
            if required:
                raise ReadinessError(f"Could not inspect the final event log: {result.detail()}")
            self.log(f"Readiness warning: could not inspect event log: {result.detail()}")
            return
        for line in result.stdout.splitlines():
            if "am_anr" not in line and "ANR in " not in line:
                continue
            if not any(marker in line for marker in self.SYSTEM_ANR_MARKERS):
                continue
            match = re.match(r"\s*(\d+(?:\.\d+)?)\s+", line)
            if match is None:
                raise ReadinessError(
                    f"Could not parse the timestamp of a system ANR event: {line.strip()}"
                )
            epoch = float(match.group(1))
            if epoch < self.started_epoch - 1:
                continue
            self.log(f"Readiness: new system ANR detected: {line.strip()}")
            raise ReadinessError(f"New system ANR during readiness: {line.strip()}")

    def log_cpu_pressure(self) -> None:
        result = self.adb.run("shell", "cat", "/proc/pressure/cpu", timeout=10)
        if result.ok:
            pressure = " | ".join(line.strip() for line in result.stdout.splitlines() if line.strip())
            self.log(f"Readiness CPU pressure: {pressure or 'empty output'}")
        else:
            self.log(f"Readiness CPU pressure unavailable: {result.detail()}")

    def wait_for_stable_load(self) -> None:
        self.stage = "waiting for guest CPU load to settle"
        cpus = self.cpu_count()
        self.log_cpu_pressure()
        threshold = max(1.0, cpus * self.load_factor)
        stable = 0
        last_anr_check = self.clock() - 15
        self.log(
            f"Readiness: guest CPUs={cpus}; requiring 1-minute load <= {threshold:.2f} "
            f"for {self.stable_samples} consecutive samples"
        )
        while self.remaining() > 0:
            now = self.clock()
            if now - last_anr_check >= 15:
                self.raise_for_new_system_anr()
                last_anr_check = now
            load = self.read_loadavg()
            if load is None:
                stable = 0
                self.last_load = "unavailable"
                self.log("Readiness warning: /proc/loadavg was unavailable or malformed")
            else:
                self.last_load = f"1m={load[0]:.2f}, 5m={load[1]:.2f}, 15m={load[2]:.2f}"
                stable = stable + 1 if load[0] <= threshold else 0
                sample = f"{self.last_load}; stable={stable}/{self.stable_samples}"
                self.samples.append(sample)
                self.log(f"Readiness load: {sample}")
            if stable >= self.stable_samples:
                return
            self.pause()
        raise ReadinessError(
            f"Guest load did not settle below {threshold:.2f}; last sample: {self.last_load}"
        )

    def raise_for_visible_anr_dialog(self) -> None:
        self.stage = "checking the final UI hierarchy for an ANR dialog"
        dump = self.adb.run(
            "shell", "uiautomator", "dump", "/sdcard/emulator-ready.xml", timeout=20
        )
        xml_result = self.adb.run("shell", "cat", "/sdcard/emulator-ready.xml", timeout=20)
        if not dump.ok or not xml_result.ok or "<hierarchy" not in xml_result.stdout:
            detail = dump.detail() if not dump.ok else xml_result.detail()
            raise ReadinessError(f"Final UI hierarchy could not be inspected: {detail}")
        xml = xml_result.stdout
        (self.output_dir / "readiness-final-ui.xml").write_text(xml, encoding="utf-8")
        try:
            label = find_anr_label(xml)
        except Exception as error:
            raise ReadinessError(f"Could not parse final UI hierarchy: {error}") from error
        if label is not None:
            raise ReadinessError(f"ANR dialog is visible before app installation: {label}")
        self.log("Readiness: no ANR dialog in the final UI hierarchy")

    def capture_diagnostics(self, reason: str) -> None:
        if self.diagnostics_captured:
            return
        self.diagnostics_captured = True
        self.output_dir.mkdir(parents=True, exist_ok=True)
        commands = (
            ("readiness-failure-logcat.txt", ("logcat", "-d", "-b", "all")),
            ("readiness-failure-events.txt", ("logcat", "-d", "-b", "events", "-v", "threadtime")),
            ("readiness-failure-anr-dump.txt", ("shell", "dumpsys", "activity", "lastanr")),
            ("readiness-failure-activities.txt", ("shell", "dumpsys", "activity", "activities")),
            ("readiness-failure-window.txt", ("shell", "dumpsys", "window", "policy")),
            ("readiness-failure-loadavg.txt", ("shell", "cat", "/proc/loadavg")),
            ("readiness-failure-cpu-pressure.txt", ("shell", "cat", "/proc/pressure/cpu")),
            ("readiness-failure-cpuinfo.txt", ("shell", "dumpsys", "cpuinfo")),
            ("readiness-failure-meminfo.txt", ("shell", "cat", "/proc/meminfo")),
            ("readiness-failure-anr-files.txt", ("shell", "ls", "-la", "/data/anr")),
            ("readiness-failure-ui-dump.txt", ("shell", "uiautomator", "dump", "/sdcard/emulator-ready.xml")),
            ("readiness-failure-ui.xml", ("shell", "cat", "/sdcard/emulator-ready.xml")),
        )
        self.log(f"Readiness: capturing diagnostics after {reason}")
        for filename, args in commands:
            result = self.adb.run(*args, timeout=20)
            content = (
                f"$ adb {' '.join(args)}\n"
                f"exit={result.returncode} timed_out={str(result.timed_out).lower()}\n"
                f"{result.stdout}{result.stderr}"
            )
            (self.output_dir / filename).write_text(content, encoding="utf-8")
            if filename == "readiness-failure-logcat.txt":
                for line in result.stdout.splitlines():
                    if "ANR in " in line or "am_anr" in line or "FATAL EXCEPTION" in line:
                        self.log(f"Readiness diagnostic: {line}")

    def run(self) -> None:
        self.output_dir.mkdir(parents=True, exist_ok=True)
        self.deadline = self.clock() + self.timeout_seconds
        try:
            self.started_epoch = self.device_epoch()
            self.wait_for_boot()
            if self.started_epoch is None:
                self.started_epoch = self.device_epoch()
            self.dismiss_keyguard()
            self.wait_for_broadcast_idle()
            self.wait_for_keyguard()
            self.wait_for_stable_load()
            self.raise_for_new_system_anr(required=True)
            self.raise_for_visible_anr_dialog()
            (self.output_dir / "readiness-success.txt").write_text(
                "ready=true\n" + "\n".join(self.samples) + "\n", encoding="utf-8"
            )
            self.log("Readiness: emulator is ready for app installation and UI automation")
        except ReadinessError as error:
            self.capture_diagnostics(str(error))
            raise
        except Exception as error:
            self.capture_diagnostics(f"unexpected error: {error}")
            raise ReadinessError(f"Unexpected readiness failure: {error}") from error


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--adb", default="adb", help=argparse.SUPPRESS)
    parser.add_argument("--timeout", type=float, default=240, help=argparse.SUPPRESS)
    parser.add_argument("--poll-interval", type=float, default=3, help=argparse.SUPPRESS)
    parser.add_argument("--stable-samples", type=int, default=3, help=argparse.SUPPRESS)
    parser.add_argument("--load-factor", type=float, default=2.0, help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    if args.timeout <= 0 or args.poll_interval <= 0 or args.stable_samples < 1 or args.load_factor <= 0:
        parser.error("timeout, poll interval, stable samples, and load factor must be positive")
    readiness = EmulatorReadiness(
        Adb(args.adb),
        args.output_dir,
        timeout_seconds=args.timeout,
        poll_interval=args.poll_interval,
        stable_samples=args.stable_samples,
        load_factor=args.load_factor,
    )
    try:
        readiness.run()
    except ReadinessError as error:
        print(f"::error title=Emulator readiness failed::{error}", flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
