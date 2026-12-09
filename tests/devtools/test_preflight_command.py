"""Integration tests for the preflight CLI command."""

import contextlib
import io
import unittest
from unittest.mock import patch

from devtools import cli


class PreflightCommandTests(unittest.TestCase):

    def result(self, *, ok=True, ready=True, needs_prepare=False):
        return {
            "ok": ok,
            "ready": ready,
            "needs_prepare": needs_prepare,
            "sdk_root": "/sdk",
            "checks": [
                {
                    "name": "system",
                    "status": "PASS",
                    "detail": "Linux",
                    "source": "environment",
                },
                {
                    "name": "aidl_36",
                    "status": "PASS" if ready else (
                        "ACTION_REQUIRED" if needs_prepare else "FAIL"
                    ),
                    "detail": "SDK state",
                    "source": "android_sdk",
                },
            ],
        }

    def invoke(self, result):
        output = io.StringIO()
        with patch(
            "devtools.preflight.inspect_preflight",
            return_value=result,
        ):
            with contextlib.redirect_stdout(output):
                code = cli.main(["preflight"])
        return code, output.getvalue()

    def test_ready_returns_zero(self):
        code, output = self.invoke(self.result())
        self.assertEqual(code, 0)
        self.assertIn("Preflight: READY", output)
        self.assertIn("[environment]", output)
        self.assertIn("[android_sdk]", output)

    def test_needs_prepare_returns_one(self):
        code, output = self.invoke(
            self.result(ready=False, needs_prepare=True)
        )
        self.assertEqual(code, 1)
        self.assertIn("Preflight: NEEDS PREPARE", output)

    def test_failure_returns_one(self):
        code, output = self.invoke(
            self.result(ok=False, ready=False)
        )
        self.assertEqual(code, 1)
        self.assertIn("Preflight: FAIL", output)

    def test_default_cli_registers_preflight_handler(self):
        handlers = cli._default_handlers()
        self.assertIsNot(handlers["preflight"], cli._not_implemented)


if __name__ == "__main__":
    unittest.main()
