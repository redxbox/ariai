"""Tests for display parsing, enabled-node filtering, and ANR detection."""

from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import ui_tap
from ui_anr import find_anr_label


ENABLED_XML = """<hierarchy>
  <node text="Open" content-desc="" enabled="false" visible-to-user="true" bounds="[0,0][100,100]" />
  <node text="Open" content-desc="" enabled="true" visible-to-user="true" bounds="[100,100][200,200]" />
</hierarchy>"""
DISABLED_XML = """<hierarchy>
  <node text="Open" content-desc="" enabled="false" visible-to-user="true" bounds="[0,0][100,100]" />
</hierarchy>"""


class UiTapTests(unittest.TestCase):
    def setUp(self) -> None:
        ui_tap._SCREEN_SIZE = None

    def tearDown(self) -> None:
        ui_tap._SCREEN_SIZE = None

    def test_screen_size_uses_physical_size_not_override(self) -> None:
        with patch.object(
            ui_tap,
            "run_adb",
            return_value="Physical size: 810x1800\nOverride size: 1080x2400\n",
        ):
            self.assertEqual(ui_tap.screen_size(), (810, 1800))

    def test_screen_size_fails_fast_when_physical_size_is_missing(self) -> None:
        with patch.object(ui_tap, "run_adb", return_value="Override size: 1080x2400\n"):
            with self.assertRaisesRegex(RuntimeError, "Physical size"):
                ui_tap.screen_size()

    def test_enabled_only_skips_disabled_confirmation_buttons(self) -> None:
        ui_tap._SCREEN_SIZE = (810, 1800)
        self.assertTrue(ui_tap.is_visible(ENABLED_XML, "Open", exact_only=True, enabled_only=True))
        self.assertEqual(
            ui_tap.locate(ENABLED_XML, "Open", exact_only=True, enabled_only=True),
            (150, 150),
        )
        self.assertFalse(ui_tap.is_visible(DISABLED_XML, "Open", exact_only=True, enabled_only=True))
        self.assertIsNone(ui_tap.locate(DISABLED_XML, "Open", exact_only=True, enabled_only=True))

    def test_enabled_filter_is_opt_in_for_existing_callers(self) -> None:
        ui_tap._SCREEN_SIZE = (810, 1800)
        self.assertTrue(ui_tap.is_visible(DISABLED_XML, "Open", exact_only=True))

    def test_anr_detection_distinguishes_dialog_from_ordinary_text(self) -> None:
        self.assertEqual(
            find_anr_label('<hierarchy><node text="System UI isn\'t responding" /></hierarchy>'),
            "System UI isn't responding",
        )
        self.assertEqual(
            find_anr_label('<hierarchy><node text="System UI isn’t responding" /></hierarchy>'),
            "System UI isn’t responding",
        )
        self.assertIsNone(find_anr_label('<hierarchy><node text="Choose model" /></hierarchy>'))
        self.assertIsNone(
            find_anr_label(
                '<hierarchy><node text="System UI isn\'t responding" visible-to-user="false" /></hierarchy>'
            )
        )


if __name__ == "__main__":
    unittest.main()
