"""Pure parsers for the bounded Android emulator readiness gate."""

from __future__ import annotations

import re

from emulator_common import ReadinessError


SYSTEM_ANR_MARKERS = (
    "com.android.systemui",
    "com.android.phone",
    "com.android.launcher",
    "nexuslauncher",
    "com.android.process.media",
    "com.android.providers.media",
)
LAUNCHER_MARKERS = ("com.android.launcher", "nexuslauncher")
FOCUS_FIELDS = ("mCurrentFocus", "mFocusedApp")

KEYGUARD_TRUE_PATTERNS = (
    r"mShowingLockscreen\s*=\s*true",
    r"mDreamingLockscreen\s*=\s*true",
    r"mKeyguardShowing\s*=\s*true",
    r"isStatusBarKeyguardShowing\s*=\s*true",
    r"mIsStatusBarKeyguardShowing\s*=\s*true",
)
KEYGUARD_FALSE_PATTERNS = tuple(
    pattern.replace("true", "false") for pattern in KEYGUARD_TRUE_PATTERNS
)
KEYGUARD_DELEGATE_RE = re.compile(
    r"(?ms)^(?P<indent>[ \t]*)KeyguardServiceDelegate[ \t]*\n"
    r"(?P<body>.*?)(?=^(?P=indent)\S|\Z)"
)
KEYGUARD_SHOWING_RE = re.compile(
    r"(?m)^[ \t]+showing[ \t]*=[ \t]*(true|false)[ \t]*$"
)
FOCUS_RE = re.compile(
    r"(?m)^[ \t]*(mCurrentFocus|mFocusedApp)[ \t]*=[ \t]*(.*?)[ \t]*$"
)
ANR_EPOCH_RE = re.compile(r"\s*(\d+(?:\.\d+)?)\s+")


def _legacy_keyguard_state(output: str) -> bool | None:
    if any(re.search(pattern, output) for pattern in KEYGUARD_TRUE_PATTERNS):
        return True
    if any(re.search(pattern, output) for pattern in KEYGUARD_FALSE_PATTERNS):
        return False
    return None


def parse_keyguard_state(output: str) -> bool | None:
    """Parse API 36's delegate format and older policy formats.

    Only the showing field inside KeyguardServiceDelegate is authoritative for
    the new format; an unrelated generic ``showing=`` line is not sufficient.
    """
    delegate = KEYGUARD_DELEGATE_RE.search(output)
    if delegate is not None:
        showing = KEYGUARD_SHOWING_RE.search(delegate.group("body"))
        if showing is not None:
            return showing.group(1) == "true"
    return _legacy_keyguard_state(output)


def parse_launcher_focus(
    output: str,
    markers: tuple[str, ...] = LAUNCHER_MARKERS,
) -> tuple[bool, str]:
    """Return whether both focused fields name the launcher, plus their state."""
    values = dict(FOCUS_RE.findall(output))
    detail = " | ".join(
        f"{name}={values[name]}" for name in FOCUS_FIELDS if name in values
    )
    if set(values) != set(FOCUS_FIELDS):
        return False, detail or "focused-window fields were not present in dumpsys output"
    is_launcher = all(
        value != "null" and any(marker in value for marker in markers)
        for value in values.values()
    )
    return is_launcher, detail


def _is_system_anr(line: str, markers: tuple[str, ...]) -> bool:
    has_anr_marker = "am_anr" in line or "ANR in " in line
    return has_anr_marker and any(marker in line for marker in markers)


def _event_epoch(line: str) -> float:
    match = ANR_EPOCH_RE.match(line)
    if match is None:
        raise ReadinessError(
            f"Could not parse the timestamp of a system ANR event: {line.strip()}"
        )
    return float(match.group(1))


def find_new_system_anr(
    output: str,
    started_epoch: float,
    markers: tuple[str, ...] = SYSTEM_ANR_MARKERS,
) -> str | None:
    """Return the first new system ANR line, rejecting malformed timestamps."""
    candidates = (
        line.strip()
        for line in output.splitlines()
        if _is_system_anr(line, markers)
    )
    for line in candidates:
        if _event_epoch(line) >= started_epoch - 1:
            return line
    return None


def parse_cpu_count(output: str) -> int | None:
    match = re.search(r"\d+", output)
    if match is None:
        return None
    value = int(match.group(0))
    return value if value >= 1 else None


def parse_loadavg(output: str) -> tuple[float, float, float] | None:
    fields = output.split()
    if len(fields) < 3:
        return None
    try:
        return float(fields[0]), float(fields[1]), float(fields[2])
    except ValueError:
        return None
