"""Deterministic tests for the bounded emulator readiness gate."""

from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from emulator_ready import CommandResult, EmulatorReadiness, ReadinessError
from emulator_ready_fakes import (
    ANR_XML,
    LAUNCHER_WINDOW,
    OTHER_WINDOW,
    FakeAdb,
    FakeClock,
    make_handler,
)


class EmulatorReadinessTests(unittest.TestCase):
    def readiness(self, directory: str, handler, *, timeout=30, clock=None):
        clock = clock or FakeClock()
        return EmulatorReadiness(
            FakeAdb(handler),
            Path(directory),
            timeout_seconds=timeout,
            poll_interval=1,
            stable_samples=3,
            sleep=clock.sleep,
            clock=clock,
        )

    def test_waits_for_consecutive_low_load_samples(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            handler = make_handler(loads=("12 12 12 1/1 1", "3 3 3 1/1 1", "2 2 2 1/1 1", "1 1 1 1/1 1"))
            readiness = self.readiness(directory, handler)
            readiness.run()
            self.assertTrue((Path(directory) / "readiness-success.txt").is_file())
            self.assertEqual(len(readiness.samples), 4)
            self.assertIn("stable=3/3", readiness.samples[-1])

    def test_high_load_times_out_and_captures_diagnostics(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(
                directory,
                make_handler(loads=("12 12 12 1/1 1",)),
                timeout=4,
            )
            with self.assertRaisesRegex(ReadinessError, "load did not settle"):
                readiness.run()
            self.assertTrue((Path(directory) / "readiness-failure-logcat.txt").is_file())
            self.assertFalse((Path(directory) / "readiness-success.txt").exists())

    def test_new_system_anr_aborts_before_app_install(self) -> None:
        event = "1001 650 2033 I am_anr : [0,996,com.android.systemui,818,executing service]\n"
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(directory, make_handler(events=event))
            with self.assertRaisesRegex(ReadinessError, "New system ANR"):
                readiness.run()
            self.assertTrue((Path(directory) / "readiness-failure-events.txt").is_file())

    def test_event_inspection_uses_device_time_window_not_last_120_lines(self) -> None:
        # AOSP pads epoch seconds to 19 columns and includes milliseconds.
        event = "             1001.774 645 2037 I am_anr  : [0,995,com.android.phone,818,executing service]\n"
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(directory, make_handler(events=event))
            with self.assertRaisesRegex(ReadinessError, "New system ANR"):
                readiness.run()
            event_calls = [
                call for call in readiness.adb.calls
                if call[0][:4] == ("logcat", "-d", "-b", "events")
                and "epoch" in call[0]
            ]
            self.assertTrue(event_calls)
            for args, _timeout in event_calls:
                self.assertNotIn("-t", args)
                self.assertEqual(args[args.index("-T") + 1], "1000.000")
                self.assertEqual(
                    [args[index + 1] for index, value in enumerate(args) if value == "-v"],
                    ["threadtime", "epoch"],
                )
                self.assertEqual(args[-2:], ("am_anr:I", "*:S"))

    def test_malformed_system_anr_timestamp_is_not_silently_ignored(self) -> None:
        event = "12-27 17:57:43.774 645 2037 I am_anr  : [0,995,com.android.systemui,818,service]\n"
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(directory, make_handler(events=event))
            with self.assertRaisesRegex(ReadinessError, "Could not parse the timestamp"):
                readiness.run()

    def test_old_anr_does_not_poison_a_new_readiness_window(self) -> None:
        event = "900 650 2033 I am_anr : [0,996,com.android.systemui,818,executing service]\n"
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(directory, make_handler(events=event))
            readiness.run()
            self.assertTrue((Path(directory) / "readiness-success.txt").is_file())

    def test_visible_anr_dialog_is_not_accepted_as_ready(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(directory, make_handler(ui_xml=ANR_XML))
            with self.assertRaisesRegex(ReadinessError, "ANR dialog is visible"):
                readiness.run()

    def test_final_ui_inspection_failure_is_not_ready(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(
                directory,
                make_handler(ui_result=CommandResult(1, stderr="wedged")),
            )
            with self.assertRaisesRegex(ReadinessError, "Final UI hierarchy"):
                readiness.run()

    def test_keyguard_is_dismissed_only_when_observed_showing(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            handler = make_handler(keyguard_states=[True, False])
            readiness = self.readiness(directory, handler)
            readiness.run()
            dismissals = [call for call in readiness.adb.calls if call[0] == ("shell", "wm", "dismiss-keyguard")]
            self.assertEqual(len(dismissals), 1)

    def test_already_cleared_keyguard_is_not_dismissed(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(directory, make_handler(keyguard_states=[False]))
            readiness.run()
            dismissals = [call for call in readiness.adb.calls if call[0] == ("shell", "wm", "dismiss-keyguard")]
            self.assertEqual(dismissals, [])

    def test_unrecognized_keyguard_format_is_not_accepted_as_cleared(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(
                directory,
                make_handler(keyguard_output="PhoneWindowManager state: format unknown\n"),
            )
            with self.assertRaisesRegex(ReadinessError, "not exposed in a recognized"):
                readiness.run()
            self.assertFalse((Path(directory) / "readiness-success.txt").exists())

    def test_api_36_keyguard_delegate_field_is_recognized(self) -> None:
        output = (
            "  KeyguardServiceDelegate\n"
            "    showing=false\n"
            "    inputRestricted=false\n"
            "  Looper state:\n"
        )
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(
                directory,
                make_handler(keyguard_output=output),
            )
            readiness.run()
            self.assertTrue((Path(directory) / "readiness-success.txt").is_file())

    def test_generic_showing_field_outside_keyguard_delegate_is_not_used(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(
                directory,
                make_handler(keyguard_output="GlobalActions\n  showing=false\n"),
            )
            with self.assertRaisesRegex(ReadinessError, "not exposed in a recognized"):
                readiness.run()

    def test_launcher_focus_must_be_stable_and_uses_no_input_event(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(
                directory,
                make_handler(window_outputs=[OTHER_WINDOW, LAUNCHER_WINDOW]),
            )
            readiness.run()
            self.assertTrue(any("stable=2/2" in sample for sample in readiness.focus_samples))
            self.assertFalse(
                any("input" in call[0] for call in readiness.adb.calls),
                readiness.adb.calls,
            )

    def test_launcher_focus_timeout_names_the_window_holding_focus(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(
                directory,
                make_handler(window_outputs=[OTHER_WINDOW]),
                timeout=4,
            )
            with self.assertRaisesRegex(ReadinessError, "StatusBarWindow"):
                readiness.run()
            self.assertTrue((Path(directory) / "readiness-failure-window-dump.txt").is_file())

    def test_broadcast_idle_failure_is_explicit(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            readiness = self.readiness(
                directory,
                make_handler(broadcast_result=CommandResult(1, stderr="unsupported")),
            )
            with self.assertRaisesRegex(ReadinessError, "wait-for-broadcast-idle"):
                readiness.run()


if __name__ == "__main__":
    unittest.main()
