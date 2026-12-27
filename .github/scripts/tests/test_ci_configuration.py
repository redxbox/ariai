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


class CiConfigurationTests(unittest.TestCase):
    def test_lower_pixel_count_preserves_dp_dimensions_everywhere(self) -> None:
        workflow = WORKFLOW.read_text(encoding="utf-8")
        self.assertEqual(workflow.count("-skin 540x1200"), 3)
        self.assertNotIn("-skin 810x1800", workflow)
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


if __name__ == "__main__":
    unittest.main()
