#!/usr/bin/env python3
"""Verify that APK native libraries can run on the hosted x86_64 AOSP emulator."""

from pathlib import Path, PurePosixPath
import sys
from zipfile import BadZipFile, ZipFile


class AbiError(RuntimeError):
    """An APK is missing, unreadable, or incompatible with the emulator."""


def _abi_from_entry(name: str) -> str | None:
    parts = PurePosixPath(name).parts
    if len(parts) < 3 or parts[0] != "lib":
        return None
    if not parts[1] or not parts[-1]:
        return None
    return parts[1]


def native_abis(path: Path) -> list[str]:
    """Return the ABI directories that contain files in an APK."""
    try:
        with ZipFile(path) as apk:
            entries = (_abi_from_entry(name) for name in apk.namelist())
            return sorted(set(filter(None, entries)))
    except (BadZipFile, OSError) as error:
        raise AbiError(f"Cannot inspect {path}: {error}") from error


def validate_apk(path: Path) -> list[str]:
    """Return native ABIs, rejecting native APKs without an x86_64 binary."""
    abis = native_abis(path)
    if abis and "x86_64" not in abis:
        raise AbiError(
            f"{path} contains native libraries for {', '.join(abis)} but not x86_64; "
            "rebuild with -PariaiEmulator before using the AOSP emulator"
        )
    return abis


def main(arguments: list[str]) -> int:
    if not arguments:
        print("usage: verify_emulator_abi.py APK [APK ...]", file=sys.stderr)
        return 2
    try:
        for argument in arguments:
            path = Path(argument)
            abis = validate_apk(path)
            print(f"{path}: native ABIs: {', '.join(abis) if abis else 'none (Java/Kotlin only)'}")
    except AbiError as error:
        print(f"::error title=Emulator ABI mismatch::{error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
