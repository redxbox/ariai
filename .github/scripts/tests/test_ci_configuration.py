"""Regression checks for the hosted emulator's static CI configuration."""

from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[3]
CONFIGURE = ROOT / ".github/scripts/configure-emulator.sh"
WORKFLOW = ROOT / ".github/workflows/emulator-smoke.yml"
SMOKE = ROOT / ".github/scripts/smoke.sh"
PROVIDER = ROOT / ".github/scripts/provider-chat-ui-tests.sh"
RUNNER = ROOT / ".github/scripts/run-emulator.sh"
ACTION = ROOT / ".github/actions/emulator-runner/action.yml"


class CiConfigurationTests(unittest.TestCase):
    def test_lower_pixel_count_preserves_dp_dimensions_everywhere(self) -> None:
        workflow = WORKFLOW.read_text(encoding="utf-8")
        self.assertEqual(workflow.count("-skin 540x1200"), 2)
        self.assertNotIn("-skin 810x1800", workflow)
        self.assertEqual(workflow.count("uses: ./.github/actions/emulator-runner"), 2)
        self.assertNotIn("reactivecircus/android-emulator-runner", workflow)
        self.assertNotIn("Retry UI tests after emulator setup failure", workflow)
        self.assertNotIn("continue-on-error: true", workflow)
        for script in (SMOKE, PROVIDER):
            text = script.read_text(encoding="utf-8")
            self.assertIn("Physical size: 540x1200", text)
            self.assertIn("Physical density: 210", text)
            self.assertNotIn("Physical size: 810x1800", text)

        with tempfile.TemporaryDirectory() as directory:
            avd = Path(directory) / "test.avd"
            avd.mkdir()
            config = avd / "config.ini"
            config.write_text(
                "hw.cpu.ncore=4\n"
                "hw.ramSize=4096M\n"
                "hw.lcd.width=1080\n"
                "hw.lcd.height=2400\n"
                "hw.lcd.density=420\n"
                "disk.dataPartition.size=6G\n",
                encoding="utf-8",
            )
            environment = {"ANDROID_AVD_HOME": directory, "PATH": "/usr/bin:/bin"}
            subprocess.run(
                ["bash", str(CONFIGURE)],
                env=environment,
                check=True,
                capture_output=True,
                text=True,
            )
            values = dict(
                line.split("=", 1)
                for line in config.read_text(encoding="utf-8").splitlines()
                if "=" in line
            )
            self.assertEqual(values["hw.lcd.width"], "540")
            self.assertEqual(values["hw.lcd.height"], "1200")
            self.assertEqual(values["hw.lcd.density"], "210")
            self.assertEqual(values["hw.cpu.ncore"], "2")
            self.assertEqual(values["hw.ramSize"], "2560M")
            self.assertEqual(int(values["hw.lcd.width"]) * 420, int(values["hw.lcd.density"]) * 1080)
            self.assertEqual(int(values["hw.lcd.height"]) * 420, int(values["hw.lcd.density"]) * 2400)

    def test_direct_runner_preserves_display_and_uploads_launch_diagnostics(self) -> None:
        workflow = WORKFLOW.read_text(encoding="utf-8")
        runner = RUNNER.read_text(encoding="utf-8")
        action = ACTION.read_text(encoding="utf-8")
        self.assertEqual(workflow.count("emulator-launch.log"), 2)
        self.assertIn("ARIAI_TEST_SCRIPT: ${{ inputs.script }}", action)
        self.assertIn("ARIAI_PRE_LAUNCH_SCRIPT: ${{ inputs['pre-emulator-launch-script'] }}", action)
        self.assertIn('DISK_SIZE="${ARIAI_DISK_SIZE:-}"', runner)
        self.assertIn('adb_cmd shell settings put global window_animation_scale 0.0', runner)
        self.assertNotIn("hide_error_dialogs", runner)
        self.assertNotIn("commandlinetools-linux", runner)


if __name__ == "__main__":
    unittest.main()
