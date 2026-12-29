"""Deterministic fake-SDK tests for the direct emulator launch wrapper.

These tests execute run-emulator.sh with fake SDK binaries from fixtures/. They
verify shell orchestration only; they are not real emulator validation.
"""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[3]
RUNNER = ROOT / ".github/scripts/run-emulator.sh"
FIXTURES = Path(__file__).resolve().parent / "fixtures" / "emulator-runner"
RUNNER_OPTIONS = {
    "ARIAI_API_LEVEL": "36",
    "ARIAI_ARCH": "x86_64",
    "ARIAI_TARGET": "default",
    "ARIAI_PROFILE": "pixel_6",
    "ARIAI_BOOT_TIMEOUT": "4",
    "ARIAI_DISABLE_SPELLCHECKER": "true",
    "ARIAI_EMULATOR_OPTIONS": (
        "-no-snapshot -no-window -gpu swiftshader_indirect "
        "-noaudio -no-boot-anim -skin 540x1200"
    ),
    "ARIAI_PRE_LAUNCH_SCRIPT": "bash .github/scripts/configure-emulator.sh",
    "ARIAI_TEST_SCRIPT": (
        "printf 'test-script:%s\\n' \"$ANDROID_SERIAL\" "
        ">> \"$FAKE_STATE/calls.txt\""
    ),
    "ADB_TIMEOUT": "3",
}


class EmulatorRunnerTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temporary_directory = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary_directory.name)
        self.state = self.root / "state"
        self.state.mkdir()
        self.calls = self.state / "calls.txt"
        self.calls.touch()
        (self.state / "booted").touch()
        self.avd_home = self.root / "avd"
        self.avd_home.mkdir()
        home = self.root / "home"
        home.mkdir()
        self.sdk = self.root / "sdk"
        self.fake_bin = self.root / "bin"
        self._make_tools()
        self.environment = os.environ.copy()
        self.environment.update(RUNNER_OPTIONS)
        self.environment.update(
            {
                "PATH": f"{self.fake_bin}:/usr/bin:/bin",
                "HOME": str(home),
                "FAKE_STATE": str(self.state),
                "GITHUB_WORKSPACE": str(ROOT),
                "ANDROID_HOME": str(self.sdk),
                "ANDROID_AVD_HOME": str(self.avd_home),
                "ARIAI_EMULATOR_LOG": str(self.root / "emulator-launch.log"),
            }
        )

    def tearDown(self) -> None:
        self.temporary_directory.cleanup()

    @staticmethod
    def _copy_executable(source: Path, destination: Path) -> None:
        shutil.copyfile(source, destination)
        destination.chmod(0o755)

    def _make_tools(self) -> None:
        self.fake_bin.mkdir()
        (self.sdk / "emulator").mkdir(parents=True)
        for name in ("sdkmanager", "avdmanager", "adb"):
            self._copy_executable(FIXTURES / name, self.fake_bin / name)
        self._copy_executable(
            FIXTURES / "emulator",
            self.sdk / "emulator" / "emulator",
        )

    def run_runner(self, *, timeout: int = 20) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            ["bash", str(RUNNER)],
            cwd=ROOT,
            env=self.environment,
            capture_output=True,
            text=True,
            timeout=timeout,
            check=False,
        )

    def failure_detail(self, result: subprocess.CompletedProcess[str]) -> str:
        config = self.avd_home / "test.avd" / "config.ini"
        return (
            f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}\n"
            f"calls:\n{self.calls.read_text()}\n"
            f"config:\n{config.read_text() if config.exists() else 'missing'}"
        )

    def test_launch_has_no_synthetic_input_and_preserves_avd_contract(self) -> None:
        result = self.run_runner()
        self.assertEqual(result.returncode, 0, self.failure_detail(result))
        calls = self.calls.read_text()
        self.assertNotIn(" shell input ", calls)
        self.assertNotIn("keyevent", calls)
        self.assertIn("test-script:emulator-5554", calls)
        self.assertIn("adb:-s emulator-5554 emu kill", calls)
        lines = calls.splitlines()
        boot = next(i for i, line in enumerate(lines) if "getprop sys.boot_completed" in line)
        settings = next(i for i, line in enumerate(lines) if "window_animation_scale" in line)
        test = next(i for i, line in enumerate(lines) if line.startswith("test-script:"))
        self.assertLess(boot, settings)
        self.assertLess(settings, test)
        self._assert_avd_config()
        emulator = next(line for line in lines if line.startswith("emulator:"))
        self.assertIn("-port 5554 -avd test", emulator)
        self.assertIn("-skin 540x1200", emulator)

    def _assert_avd_config(self) -> None:
        config = (self.avd_home / "test.avd" / "config.ini").read_text()
        values = [line for line in config.splitlines() if "=" in line]
        for expected in (
            "hw.cpu.ncore=2",
            "hw.ramSize=2560M",
            "hw.lcd.width=540",
            "hw.lcd.height=1200",
            "hw.lcd.density=210",
            "disk.dataPartition.size=6G",
        ):
            self.assertEqual(values.count(expected), 1, config)
        self.assertEqual(sum(line.startswith("disk.dataPartition.size=") for line in values), 1)

    def test_soft_ime_is_enabled_after_boot_and_before_the_test_script(self) -> None:
        result = self.run_runner()
        self.assertEqual(result.returncode, 0, self.failure_detail(result))
        lines = self.calls.read_text().splitlines()
        boot = next(i for i, line in enumerate(lines) if "getprop sys.boot_completed" in line)
        ime = next(
            i for i, line in enumerate(lines)
            if "settings put secure show_ime_with_hard_keyboard 1" in line
        )
        test = next(i for i, line in enumerate(lines) if line.startswith("test-script:"))
        self.assertLess(boot, ime)
        self.assertLess(ime, test)

    def test_test_script_exit_status_is_preserved(self) -> None:
        self.environment["ARIAI_TEST_SCRIPT"] = "exit 7"
        result = self.run_runner()
        self.assertEqual(result.returncode, 7, self.failure_detail(result))
        self.assertNotIn(" shell input ", self.calls.read_text())
        self.assertIn("adb:-s emulator-5554 emu kill", self.calls.read_text())

    def test_boot_timeout_never_runs_test_or_injects_input(self) -> None:
        (self.state / "booted").unlink()
        self.environment["ARIAI_BOOT_TIMEOUT"] = "1"
        result = self.run_runner()
        self.assertNotEqual(result.returncode, 0, self.failure_detail(result))
        calls = self.calls.read_text()
        self.assertNotIn("test-script:", calls)
        self.assertNotIn(" shell input ", calls)
        self.assertNotIn("keyevent", calls)
        self.assertIn("Timed out waiting for sys.boot_completed", result.stdout)


if __name__ == "__main__":
    unittest.main()
