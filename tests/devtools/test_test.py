"""Tests for the Legacy Termux ARM64 test adapter."""

import argparse
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from devtools import test as test_adapter


class TestAdapterTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.root = Path(self.temp_dir.name)
        self.script = self.root / "termux-arm64-test.sh"
        self.script.write_text("#!/bin/sh\n")
        self.script.chmod(0o700)

        self.script_patch = patch.object(
            test_adapter, "TEST_SCRIPT", self.script
        )
        self.script_patch.start()
        self.addCleanup(self.script_patch.stop)

        self.root_patch = patch.object(
            test_adapter, "ROOT", self.root
        )
        self.root_patch.start()
        self.addCleanup(self.root_patch.stop)

        self.addCleanup(self.temp_dir.cleanup)

    @patch("devtools.test.subprocess.run")
    def test_default_variant_and_test_class(self, run):
        run.return_value = Mock(returncode=0)

        result = test_adapter.run(argparse.Namespace())

        self.assertEqual(result, 0)
        args, kwargs = run.call_args
        self.assertEqual(args[0], [str(self.script)])
        self.assertEqual(kwargs["cwd"], str(self.root))
        self.assertFalse(kwargs["check"])
        self.assertEqual(kwargs["env"]["TEST_VARIANT"], "foss")
        self.assertEqual(
            kwargs["env"]["TEST_CLASS"],
            test_adapter.DEFAULT_TEST_CLASS,
        )

    @patch("devtools.test.subprocess.run")
    def test_foss_variant_is_forwarded(self, run):
        run.return_value = Mock(returncode=0)

        result = test_adapter.run(
            argparse.Namespace(variant="foss")
        )

        self.assertEqual(result, 0)
        self.assertEqual(
            run.call_args.kwargs["env"]["TEST_VARIANT"], "foss"
        )

    @patch("devtools.test.subprocess.run")
    def test_gms_variant_is_forwarded(self, run):
        run.return_value = Mock(returncode=0)

        result = test_adapter.run(
            argparse.Namespace(variant="gms")
        )

        self.assertEqual(result, 0)
        self.assertEqual(
            run.call_args.kwargs["env"]["TEST_VARIANT"], "gms"
        )

    @patch("devtools.test.subprocess.run")
    def test_custom_test_class_is_forwarded(self, run):
        run.return_value = Mock(returncode=0)
        test_class = "example.CustomTest"

        result = test_adapter.run(
            argparse.Namespace(test_class=test_class)
        )

        self.assertEqual(result, 0)
        self.assertEqual(
            run.call_args.kwargs["env"]["TEST_CLASS"], test_class
        )

    @patch.dict(os.environ, {"EXISTING_TEST_ENV": "preserved"})
    @patch("devtools.test.subprocess.run")
    def test_existing_environment_is_preserved(self, run):
        run.return_value = Mock(returncode=0)

        test_adapter.run(argparse.Namespace())

        env = run.call_args.kwargs["env"]
        self.assertEqual(env["EXISTING_TEST_ENV"], "preserved")

    def test_invalid_variant_is_rejected(self):
        with patch("devtools.test.subprocess.run") as run:
            result = test_adapter.run(
                argparse.Namespace(variant="invalid")
            )

        self.assertEqual(result, 2)
        run.assert_not_called()

    def test_missing_script_returns_failure(self):
        self.script.unlink()

        with patch("devtools.test.subprocess.run") as run:
            result = test_adapter.run(argparse.Namespace())

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_non_executable_script_returns_failure(self):
        self.script.chmod(0o600)

        with patch("devtools.test.subprocess.run") as run:
            result = test_adapter.run(argparse.Namespace())

        self.assertEqual(result, 1)
        run.assert_not_called()

    @patch("devtools.test.subprocess.run")
    def test_preserves_legacy_runner_exit_code(self, run):
        run.return_value = Mock(returncode=17)

        result = test_adapter.run(argparse.Namespace())

        self.assertEqual(result, 17)

    @patch(
        "devtools.test.subprocess.run",
        side_effect=OSError("execution unavailable"),
    )
    def test_os_error_returns_failure(self, run):
        result = test_adapter.run(argparse.Namespace())

        self.assertEqual(result, 1)


if __name__ == "__main__":
    unittest.main()
