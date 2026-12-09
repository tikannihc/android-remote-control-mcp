"""Tests for combined read-only preflight inspection."""

import unittest
from unittest.mock import patch

from devtools.preflight import inspect_preflight


class PreflightTests(unittest.TestCase):

    def environment(self, ok=True):
        return {
            "ok": ok,
            "checks": [
                {"name": "system", "status": "PASS" if ok else "FAIL",
                 "detail": "environment"},
            ],
        }

    def sdk(self, ok=True, ready=True, needs_prepare=False):
        return {
            "ok": ok,
            "ready": ready,
            "needs_prepare": needs_prepare,
            "sdk_root": "/sdk",
            "checks": [
                {"name": "aidl_36",
                 "status": "PASS" if ready else (
                     "ACTION_REQUIRED" if needs_prepare else "FAIL"
                 ),
                 "detail": "sdk"},
            ],
        }

    def inspect(self, environment=None, sdk=None):
        with patch(
            "devtools.preflight.environment.inspect_environment",
            return_value=environment or self.environment(),
        ) as env_inspector, patch(
            "devtools.preflight.android_sdk.inspect_android_sdk",
            return_value=sdk or self.sdk(),
        ) as sdk_inspector:
            result = inspect_preflight()

        env_inspector.assert_called_once_with()
        sdk_inspector.assert_called_once_with()
        return result

    def test_all_pass_means_ready(self):
        result = self.inspect()
        self.assertTrue(result["ok"])
        self.assertTrue(result["ready"])
        self.assertFalse(result["needs_prepare"])
        self.assertEqual(len(result["checks"]), 2)

    def test_environment_failure_fails_preflight(self):
        result = self.inspect(environment=self.environment(False))
        self.assertFalse(result["ok"])
        self.assertFalse(result["ready"])

    def test_sdk_failure_fails_preflight(self):
        result = self.inspect(sdk=self.sdk(ok=False, ready=False))
        self.assertFalse(result["ok"])
        self.assertFalse(result["ready"])

    def test_aidl_action_required_needs_prepare_but_is_not_failure(self):
        result = self.inspect(
            sdk=self.sdk(ready=False, needs_prepare=True)
        )
        self.assertTrue(result["ok"])
        self.assertFalse(result["ready"])
        self.assertTrue(result["needs_prepare"])

    def test_environment_and_sdk_checks_are_combined(self):
        result = self.inspect()
        names = [item["name"] for item in result["checks"]]
        self.assertIn("system", names)
        self.assertIn("aidl_36", names)

    def test_check_groups_preserve_source(self):
        result = self.inspect()
        self.assertEqual(
            result["checks"][0]["source"], "environment"
        )
        self.assertEqual(
            result["checks"][1]["source"], "android_sdk"
        )


if __name__ == "__main__":
    unittest.main()
