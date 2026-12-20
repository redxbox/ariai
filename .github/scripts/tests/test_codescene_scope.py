"""Full-scan scope preflight tests."""

from pathlib import Path
import tempfile
import unittest

from codescene_test_support import cs, make_client, response


class ScopePreflightTests(unittest.TestCase):
    def test_api_verified_full_scan_and_no_config_secret_is_saved(self) -> None:
        client, _ = make_client(
            lambda _: response(
                200,
                {
                    "config": {
                        "scan-all-code-in-project": True,
                        "pm": {"password": "do-not-export"},
                    }
                },
            )
        )
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            result = cs.verify_full_code_health_scope(client, output, user_confirmed=False)
            saved = (output / "scope-preflight.json").read_text()
        self.assertEqual(result["verification"], "api-verified")
        self.assertTrue(result["full_code_health_scope_verified"])
        self.assertNotIn("do-not-export", saved)
        self.assertNotIn("pm", saved)

    def test_explicit_false_cannot_be_overridden_by_confirmation(self) -> None:
        client, _ = make_client(
            lambda _: response(200, {"config": {"scan-all-code-in-project": False}})
        )
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "disabled"):
                cs.verify_full_code_health_scope(client, Path(directory), user_confirmed=True)

    def test_unavailable_config_requires_explicit_confirmation(self) -> None:
        client, _ = make_client(lambda _: response(403, {"error": "forbidden"}))
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "Cannot verify"):
                cs.verify_full_code_health_scope(client, Path(directory), user_confirmed=False)
        with tempfile.TemporaryDirectory() as directory:
            result = cs.verify_full_code_health_scope(client, Path(directory), user_confirmed=True)
        self.assertEqual(result["verification"], "user-confirmed")
        self.assertFalse(result["full_code_health_scope_verified"])

    def test_missing_setting_also_requires_confirmation(self) -> None:
        client, _ = make_client(lambda _: response(200, {"config": {}}))
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaisesRegex(cs.CodeSceneError, "Cannot verify"):
                cs.verify_full_code_health_scope(client, Path(directory), user_confirmed=False)
