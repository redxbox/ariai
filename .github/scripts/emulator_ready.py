#!/usr/bin/env python3
"""Wait for an emulator to become quiet before installing or driving an app.

``sys.boot_completed=1`` is necessary but not sufficient: SystemUI, Keyguard and
MediaProvider can still be starting while the host is already running adb commands.
This helper uses bounded, observable checks instead of a fixed sleep. It never
dismisses an ANR dialog and never treats an inspection error as a healthy result.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from pathlib import Path
import sys
import time
from typing import Callable, TypedDict, Unpack

from emulator_common import Adb, CommandResult, ReadinessError
from emulator_ready_parsing import (
    LAUNCHER_MARKERS as DEFAULT_LAUNCHER_MARKERS,
    SYSTEM_ANR_MARKERS as DEFAULT_SYSTEM_ANR_MARKERS,
    find_new_system_anr,
    parse_cpu_count,
    parse_keyguard_state,
    parse_launcher_focus,
    parse_loadavg,
)
from ui_anr import find_anr_label


@dataclass(frozen=True)
class ReadinessSettings:
    timeout_seconds: float = 240
    poll_interval: float = 3
    stable_samples: int = 3
    load_factor: float = 2.0
    sleep: Callable[[float], None] = time.sleep
    clock: Callable[[], float] = time.monotonic


class ReadinessOptions(TypedDict, total=False):
    timeout_seconds: float
    poll_interval: float
    stable_samples: int
    load_factor: float
    sleep: Callable[[float], None]
    clock: Callable[[], float]


CRITICAL_LOG_MARKERS = ("ANR in ", "am_anr", "FATAL EXCEPTION")
DIAGNOSTIC_COMMANDS = (
    ("readiness-failure-logcat.txt", ("logcat", "-d", "-b", "all")),
    ("readiness-failure-events.txt", ("logcat", "-d", "-b", "events", "-v", "threadtime")),
    ("readiness-failure-anr-dump.txt", ("shell", "dumpsys", "activity", "lastanr")),
    ("readiness-failure-activities.txt", ("shell", "dumpsys", "activity", "activities")),
    ("readiness-failure-window.txt", ("shell", "dumpsys", "window", "policy")),
    ("readiness-failure-window-dump.txt", ("shell", "dumpsys", "window")),
    ("readiness-failure-loadavg.txt", ("shell", "cat", "/proc/loadavg")),
    ("readiness-failure-cpu-pressure.txt", ("shell", "cat", "/proc/pressure/cpu")),
    ("readiness-failure-cpuinfo.txt", ("shell", "dumpsys", "cpuinfo")),
    ("readiness-failure-meminfo.txt", ("shell", "cat", "/proc/meminfo")),
    ("readiness-failure-anr-files.txt", ("shell", "ls", "-la", "/data/anr")),
    ("readiness-failure-ui-dump.txt", ("shell", "uiautomator", "dump", "/sdcard/emulator-ready.xml")),
    ("readiness-failure-ui.xml", ("shell", "cat", "/sdcard/emulator-ready.xml")),
)


def _ui_inspection_error(dump: CommandResult, xml_result: CommandResult) -> str | None:
    if not dump.ok:
        return dump.detail()
    if not xml_result.ok:
        return xml_result.detail()
    if "<hierarchy" not in xml_result.stdout:
        return "response did not contain a UI hierarchy"
    return None


def _anr_label(xml: str) -> str | None:
    try:
        return find_anr_label(xml)
    except Exception as error:
        raise ReadinessError(f"Could not parse final UI hierarchy: {error}") from error


class EmulatorReadiness:
    """Bounded readiness check with injectable clock/adb for deterministic tests."""

    SYSTEM_ANR_MARKERS = DEFAULT_SYSTEM_ANR_MARKERS
    LAUNCHER_MARKERS = DEFAULT_LAUNCHER_MARKERS
    FOCUS_STABLE_SAMPLES = 2

    def __init__(
        self,
        adb: Adb,
        output_dir: Path,
        **options: Unpack[ReadinessOptions],
    ) -> None:
        settings = ReadinessSettings(**options)
        self.adb = adb
        self.output_dir = output_dir
        self.timeout_seconds = settings.timeout_seconds
        self.poll_interval = settings.poll_interval
        self.stable_samples = settings.stable_samples
        self.load_factor = settings.load_factor
        self.sleep = settings.sleep
        self.clock = settings.clock
        self.deadline = 0.0
        self.stage = "initialization"
        self.last_load = "not sampled"
        self.last_focus = "not sampled"
        self.samples: list[str] = []
        self.focus_samples: list[str] = []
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
        # A WindowManager binder call does not need a focused app window, unlike
        # the upstream action's synthetic `input keyevent 82` MENU injection.
        result = self.adb.run("shell", "wm", "dismiss-keyguard", timeout=15)
        if not result.ok:
            raise ReadinessError(f"Keyguard dismissal failed: {result.detail()}")
        self.log("Readiness: requested keyguard dismissal through WindowManager")

    def keyguard_state(self) -> bool | None:
        result = self.adb.run("shell", "dumpsys", "window", "policy", timeout=15)
        if not result.ok:
            raise ReadinessError(f"Could not inspect keyguard state: {result.detail()}")
        return parse_keyguard_state(result.stdout)

    def _keyguard_cleared(self, state: bool | None) -> bool:
        if state is False:
            self.log("Readiness: keyguard is not showing")
            return True
        if state is None:
            raise ReadinessError(
                "Keyguard state was not exposed in a recognized dumpsys format"
            )
        self.log("Readiness: keyguard is showing; requesting WindowManager dismissal")
        self.dismiss_keyguard()
        return False

    def wait_for_keyguard(self) -> None:
        self.stage = "waiting for keyguard to clear"
        while self.remaining() > 0:
            if self._keyguard_cleared(self.keyguard_state()):
                return
            self.pause()
        raise ReadinessError("Keyguard remained visible before the readiness deadline")

    def launcher_focus_state(self) -> tuple[bool, str]:
        result = self.adb.run("shell", "dumpsys", "window", timeout=15)
        if not result.ok:
            raise ReadinessError(f"Could not inspect launcher window focus: {result.detail()}")
        return parse_launcher_focus(result.stdout, self.LAUNCHER_MARKERS)

    def _check_anr_if_due(self, last_check: float, now: float) -> float:
        if now - last_check < 15:
            return last_check
        self.raise_for_new_system_anr()
        return now

    def _record_focus_sample(self, stable: int, is_launcher: bool, detail: str) -> int:
        self.last_focus = detail
        stable = stable + 1 if is_launcher else 0
        sample = f"{detail}; stable={stable}/{self.FOCUS_STABLE_SAMPLES}"
        self.focus_samples.append(sample)
        self.log(f"Readiness focus: {sample}")
        return stable

    def wait_for_launcher_focus(self) -> None:
        """Require stable launcher input focus without injecting any key event."""
        self.stage = "waiting for stable launcher window focus"
        stable = 0
        last_anr_check = self.clock() - 15
        while self.remaining() > 0:
            now = self.clock()
            last_anr_check = self._check_anr_if_due(last_anr_check, now)
            is_launcher, detail = self.launcher_focus_state()
            stable = self._record_focus_sample(stable, is_launcher, detail)
            if stable >= self.FOCUS_STABLE_SAMPLES:
                self.log("Readiness: launcher holds focused-window and focused-activity state")
                return
            self.pause()
        raise ReadinessError(
            "Launcher did not hold stable input focus before the readiness deadline; "
            f"last focus: {self.last_focus[:1200]}"
        )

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
        value = parse_cpu_count(result.stdout) if result.ok else None
        if value is None:
            raise ReadinessError(f"Could not determine guest CPU count: {result.detail()}")
        return value

    def read_loadavg(self) -> tuple[float, float, float] | None:
        result = self.adb.run("shell", "cat", "/proc/loadavg", timeout=10)
        return parse_loadavg(result.stdout) if result.ok else None

    def _anr_baseline(self, required: bool) -> int | None:
        if self.started_epoch is not None:
            return self.started_epoch
        if required:
            raise ReadinessError("Cannot establish a device-clock baseline for ANR inspection")
        return None

    def _event_log_failed(self, result: CommandResult, required: bool) -> None:
        if required:
            raise ReadinessError(f"Could not inspect the final event log: {result.detail()}")
        self.log(f"Readiness warning: could not inspect event log: {result.detail()}")

    def _raise_for_anr_line(self, line: str | None) -> None:
        if line is None:
            return
        self.log(f"Readiness: new system ANR detected: {line}")
        raise ReadinessError(f"New system ANR during readiness: {line}")

    def raise_for_new_system_anr(self, *, required: bool = False) -> None:
        started_epoch = self._anr_baseline(required)
        if started_epoch is None:
            return
        result = self.adb.run(
            # A numeric ``-t 120`` means lines, not seconds. Use an explicit
            # device-time window so a busy boot cannot push an ANR out of a tail.
            "logcat", "-d", "-b", "events",
            "-v", "threadtime", "-v", "epoch",
            "-T", f"{started_epoch}.000",
            "am_anr:I", "*:S",
            timeout=20,
        )
        if not result.ok:
            self._event_log_failed(result, required)
            return
        line = find_new_system_anr(
            result.stdout,
            started_epoch,
            self.SYSTEM_ANR_MARKERS,
        )
        self._raise_for_anr_line(line)

    def log_cpu_pressure(self) -> None:
        result = self.adb.run("shell", "cat", "/proc/pressure/cpu", timeout=10)
        if result.ok:
            pressure = " | ".join(
                line.strip() for line in result.stdout.splitlines() if line.strip()
            )
            self.log(f"Readiness CPU pressure: {pressure or 'empty output'}")
        else:
            self.log(f"Readiness CPU pressure unavailable: {result.detail()}")

    def _record_load_sample(self, stable: int, threshold: float) -> int:
        load = self.read_loadavg()
        if load is None:
            self.last_load = "unavailable"
            self.log("Readiness warning: /proc/loadavg was unavailable or malformed")
            return 0
        self.last_load = f"1m={load[0]:.2f}, 5m={load[1]:.2f}, 15m={load[2]:.2f}"
        stable = stable + 1 if load[0] <= threshold else 0
        sample = f"{self.last_load}; stable={stable}/{self.stable_samples}"
        self.samples.append(sample)
        self.log(f"Readiness load: {sample}")
        return stable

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
            last_anr_check = self._check_anr_if_due(last_anr_check, now)
            stable = self._record_load_sample(stable, threshold)
            if stable >= self.stable_samples:
                return
            self.pause()
        raise ReadinessError(
            f"Guest load did not settle below {threshold:.2f}; last sample: {self.last_load}"
        )

    def _final_ui_xml(self) -> str:
        dump = self.adb.run(
            "shell", "uiautomator", "dump", "/sdcard/emulator-ready.xml", timeout=20
        )
        xml_result = self.adb.run("shell", "cat", "/sdcard/emulator-ready.xml", timeout=20)
        error = _ui_inspection_error(dump, xml_result)
        if error is not None:
            raise ReadinessError(f"Final UI hierarchy could not be inspected: {error}")
        return xml_result.stdout

    def raise_for_visible_anr_dialog(self) -> None:
        self.stage = "checking the final UI hierarchy for an ANR dialog"
        xml = self._final_ui_xml()
        (self.output_dir / "readiness-final-ui.xml").write_text(xml, encoding="utf-8")
        label = _anr_label(xml)
        if label is not None:
            raise ReadinessError(f"ANR dialog is visible before app installation: {label}")
        self.log("Readiness: no ANR dialog in the final UI hierarchy")

    def _log_critical_output(self, output: str) -> None:
        for line in output.splitlines():
            if any(marker in line for marker in CRITICAL_LOG_MARKERS):
                self.log(f"Readiness diagnostic: {line}")

    def _capture_diagnostic(self, filename: str, args: tuple[str, ...]) -> None:
        result = self.adb.run(*args, timeout=20)
        content = (
            f"$ adb {' '.join(args)}\n"
            f"exit={result.returncode} timed_out={str(result.timed_out).lower()}\n"
            f"{result.stdout}{result.stderr}"
        )
        (self.output_dir / filename).write_text(content, encoding="utf-8")
        if filename == "readiness-failure-logcat.txt":
            self._log_critical_output(result.stdout)

    def capture_diagnostics(self, reason: str) -> None:
        if self.diagnostics_captured:
            return
        self.diagnostics_captured = True
        self.output_dir.mkdir(parents=True, exist_ok=True)
        self.log(f"Readiness: capturing diagnostics after {reason}")
        for filename, args in DIAGNOSTIC_COMMANDS:
            self._capture_diagnostic(filename, args)

    def _check_readiness(self) -> None:
        self.started_epoch = self.device_epoch()
        self.wait_for_boot()
        if self.started_epoch is None:
            self.started_epoch = self.device_epoch()
        # Inspect before dismissing; only a confirmed showing keyguard is
        # dismissed, using WindowManager rather than synthetic MENU input.
        self.wait_for_keyguard()
        self.wait_for_broadcast_idle()
        self.wait_for_keyguard()
        self.wait_for_launcher_focus()
        self.wait_for_stable_load()
        self.wait_for_launcher_focus()
        self.raise_for_new_system_anr(required=True)
        self.raise_for_visible_anr_dialog()

    def _write_success(self) -> None:
        content = "ready=true\n" + "\n".join(self.samples + self.focus_samples) + "\n"
        (self.output_dir / "readiness-success.txt").write_text(content, encoding="utf-8")

    def run(self) -> None:
        self.output_dir.mkdir(parents=True, exist_ok=True)
        self.deadline = self.clock() + self.timeout_seconds
        try:
            self._check_readiness()
            self._write_success()
            self.log("Readiness: emulator is ready for app installation and UI automation")
        except ReadinessError as error:
            self.capture_diagnostics(str(error))
            raise
        except Exception as error:
            self.capture_diagnostics(f"unexpected error: {error}")
            raise ReadinessError(f"Unexpected readiness failure: {error}") from error


def _argument_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--adb", default="adb", help=argparse.SUPPRESS)
    parser.add_argument("--timeout", type=float, default=240, help=argparse.SUPPRESS)
    parser.add_argument("--poll-interval", type=float, default=3, help=argparse.SUPPRESS)
    parser.add_argument("--stable-samples", type=int, default=3, help=argparse.SUPPRESS)
    parser.add_argument("--load-factor", type=float, default=2.0, help=argparse.SUPPRESS)
    return parser


def _valid_arguments(args: argparse.Namespace) -> bool:
    return (
        args.timeout > 0
        and args.poll_interval > 0
        and args.stable_samples >= 1
        and args.load_factor > 0
    )


def main(argv: list[str] | None = None) -> int:
    parser = _argument_parser()
    args = parser.parse_args(argv)
    if not _valid_arguments(args):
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
