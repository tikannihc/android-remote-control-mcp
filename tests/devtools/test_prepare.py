"""Tests for the legacy Prepare execution adapter."""

import os
import subprocess
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from devtools import prepare


class PrepareAdapterTests(unittest.TestCase):

    def test_calls_legacy_script_from_repository_root(self):
        completed = Mock(returncode=0)

        with patch.object(prepare, "ROOT", Path("/repo")), \
             patch.object(
                 prepare, "LEGACY_SCRIPT",
                 Path("/repo/scripts/termux-arm64-prepare.sh")
             ), \
             patch.object(Path, "is_file", return_value=True), \
             patch("devtools.prepare.os.access", return_value=True), \
             patch("devtools.prepare.subprocess.run",
                   return_value=completed) as run:
            result = prepare.run(None)

        self.assertEqual(result, 0)
        run.assert_called_once_with(
            ["/repo/scripts/termux-arm64-prepare.sh"],
            cwd="/repo",
            check=False,
        )

    def test_preserves_legacy_failure_exit_code(self):
        with patch.object(prepare, "ROOT", Path("/repo")), \
             patch.object(
                 prepare, "LEGACY_SCRIPT",
                 Path("/repo/scripts/termux-arm64-prepare.sh")
             ), \
             patch.object(Path, "is_file", return_value=True), \
             patch("devtools.prepare.os.access", return_value=True), \
             patch("devtools.prepare.subprocess.run",
                   return_value=Mock(returncode=7)):
            result = prepare.run(None)

        self.assertEqual(result, 7)

    def test_missing_legacy_script_does_not_execute(self):
        with patch.object(
            prepare, "LEGACY_SCRIPT", Path("/missing/prepare.sh")
        ), patch("devtools.prepare.subprocess.run") as run, \
             patch("devtools.prepare.sys.stderr") as stderr:
            result = prepare.run(None)

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_non_executable_script_does_not_execute(self):
        with patch.object(prepare, "ROOT", Path("/repo")), \
             patch.object(
                 prepare, "LEGACY_SCRIPT",
                 Path("/repo/scripts/termux-arm64-prepare.sh")
             ), \
             patch.object(Path, "is_file", return_value=True), \
             patch("devtools.prepare.os.access", return_value=False), \
             patch("devtools.prepare.subprocess.run") as run:
            result = prepare.run(None)

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_does_not_pass_environment_override(self):
        with patch.object(prepare, "ROOT", Path("/repo")), \
             patch.object(
                 prepare, "LEGACY_SCRIPT",
                 Path("/repo/scripts/termux-arm64-prepare.sh")
             ), \
             patch.object(Path, "is_file", return_value=True), \
             patch("devtools.prepare.os.access", return_value=True), \
             patch("devtools.prepare.subprocess.run",
                   return_value=Mock(returncode=0)) as run:
            prepare.run(None)

        self.assertNotIn("env", run.call_args.kwargs)

    def test_os_error_returns_failure(self):
        with patch.object(prepare, "ROOT", Path("/repo")), \
             patch.object(
                 prepare, "LEGACY_SCRIPT",
                 Path("/repo/scripts/termux-arm64-prepare.sh")
             ), \
             patch.object(Path, "is_file", return_value=True), \
             patch("devtools.prepare.os.access", return_value=True), \
             patch("devtools.prepare.subprocess.run",
                   side_effect=OSError("execution unavailable")):
            result = prepare.run(None)

        self.assertEqual(result, 1)


if __name__ == "__main__":
    unittest.main()
