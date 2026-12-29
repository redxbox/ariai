"""Shared adb result types for emulator readiness and its deterministic tests."""

from __future__ import annotations

from dataclasses import dataclass
import subprocess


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


class ReadinessError(RuntimeError):
    """A bounded readiness inspection failed or found an unhealthy device."""


def _text(value: str | bytes | None) -> str:
    if value is None:
        return ""
    return value.decode(errors="replace") if isinstance(value, bytes) else value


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
