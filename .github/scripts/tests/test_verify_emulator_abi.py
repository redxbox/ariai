"""Pre-launch native ABI checks for the hosted AOSP emulator."""

from contextlib import redirect_stderr
from pathlib import Path
import io
import sys
import tempfile
import unittest
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from verify_emulator_abi import AbiError, main, native_abis, validate_apk


class VerifyEmulatorAbiTests(unittest.TestCase):
    def make_apk(self, directory: str, entries: list[str]) -> Path:
        path = Path(directory) / "app-debug.apk"
        with ZipFile(path, "w") as apk:
            for entry in entries:
                apk.writestr(entry, b"test")
        return path

    def test_pure_java_apk_is_valid(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk = self.make_apk(directory, ["classes.dex", "AndroidManifest.xml"])
            self.assertEqual(native_abis(apk), [])
            self.assertEqual(validate_apk(apk), [])

    def test_dual_abi_apk_is_valid(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk = self.make_apk(
                directory,
                ["lib/arm64-v8a/libnative.so", "lib/x86_64/libnative.so"],
            )
            self.assertEqual(validate_apk(apk), ["arm64-v8a", "x86_64"])

    def test_arm_only_native_apk_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            apk = self.make_apk(directory, ["lib/arm64-v8a/libnative.so"])
            with self.assertRaisesRegex(AbiError, "not x86_64"):
                validate_apk(apk)
            with redirect_stderr(io.StringIO()):
                self.assertEqual(main([str(apk)]), 1)

    def test_missing_and_malformed_apks_are_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            missing = Path(directory) / "missing.apk"
            with self.assertRaisesRegex(AbiError, "Cannot inspect"):
                validate_apk(missing)
            malformed = Path(directory) / "malformed.apk"
            malformed.write_bytes(b"not a zip")
            with self.assertRaisesRegex(AbiError, "Cannot inspect"):
                validate_apk(malformed)

    def test_main_requires_an_apk_argument(self) -> None:
        with redirect_stderr(io.StringIO()):
            self.assertEqual(main([]), 2)


if __name__ == "__main__":
    unittest.main()
