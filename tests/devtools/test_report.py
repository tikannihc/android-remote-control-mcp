"""Tests for read-only developer workflow reports."""

import argparse
import contextlib
import io
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from devtools import report


class ReportTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.root = Path(self.temp_dir.name)
        self.logs = self.root / "logs"
        self.logs.mkdir()
        self.results = self.root / "test-results"
        self.results.mkdir()

        self.results_patch = patch.object(
            report, "DEFAULT_TEST_RESULTS", self.results
        )
        self.results_patch.start()
        self.addCleanup(self.results_patch.stop)
        self.addCleanup(self.temp_dir.cleanup)

    def write_log(self, name, content):
        path = self.logs / name
        path.write_text(content)
        return path

    def write_xml(self, directory, name, content):
        target = self.results / directory
        target.mkdir(parents=True, exist_ok=True)
        path = target / name
        path.write_text(content)
        return path

    def run_report(self, directory=None, limit=5):
        output = io.StringIO()
        args = argparse.Namespace(
            directory=str(directory) if directory else None,
            limit=limit,
        )
        with contextlib.redirect_stdout(output):
            result = report.run(args)
        return result, output.getvalue()

    def test_missing_report_directory_returns_success(self):
        missing = self.root / "missing"
        result, output = self.run_report(missing)

        self.assertEqual(result, 0)
        self.assertIn("Workflow logs: none found", output)

    def test_invalid_limit_returns_two(self):
        error = io.StringIO()
        args = argparse.Namespace(
            directory=str(self.logs),
            limit=0,
        )
        with contextlib.redirect_stderr(error):
            result = report.run(args)

        self.assertEqual(result, 2)
        self.assertIn("--limit must be at least 1", error.getvalue())

    def test_log_exit_code_zero_is_pass(self):
        self.write_log("success.log", "EXIT_CODE=0\n")
        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("[PASS] success.log", output)

    def test_log_nonzero_exit_code_is_fail(self):
        self.write_log("failure.log", "EXIT_CODE=17\n")
        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("[FAIL] failure.log", output)

    def test_log_without_exit_code_is_unknown(self):
        self.write_log("incomplete.log", "Build started\n")
        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("[UNKNOWN] incomplete.log", output)

    def test_gradle_build_successful_is_pass(self):
        self.write_log("build.log", "BUILD SUCCESSFUL in 4m 17s\n")
        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("[PASS] build.log", output)

    def test_gradle_build_failed_is_fail(self):
        self.write_log("build.log", "BUILD FAILED in 2m 10s\n")
        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("[FAIL] build.log", output)

    def test_keyboard_interrupt_is_interrupted(self):
        self.write_log("interrupted.log", "KeyboardInterrupt\n")
        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("[INTERRUPTED] interrupted.log", output)

    def test_pid_files_are_excluded(self):
        self.write_log("build.log", "BUILD SUCCESSFUL\n")
        (self.logs / "build.pid").write_text("30689\n")
        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("[PASS] build.log", output)
        self.assertNotIn("build.pid", output)

    def test_custom_directory_is_used(self):
        custom = self.root / "custom"
        custom.mkdir()
        (custom / "custom.log").write_text("EXIT_CODE=0\n")

        result, output = self.run_report(custom)

        self.assertEqual(result, 0)
        self.assertIn(str(custom), output)
        self.assertIn("[PASS] custom.log", output)

    def test_limit_selects_only_recent_logs(self):
        old = self.write_log("old.log", "EXIT_CODE=0\n")
        new = self.write_log("new.log", "EXIT_CODE=0\n")
        os.utime(old, (100, 100))
        os.utime(new, (200, 200))

        result, output = self.run_report(self.logs, limit=1)

        self.assertEqual(result, 0)
        self.assertIn("new.log", output)
        self.assertNotIn("old.log", output)

    def test_multiple_xml_files_are_aggregated(self):
        self.write_xml(
            "fossDebug",
            "TEST-one.xml",
            '<testsuite tests="5" failures="1" errors="0" skipped="1"/>',
        )
        self.write_xml(
            "fossDebug",
            "TEST-two.xml",
            '<testsuite tests="3" failures="0" errors="1" skipped="0"/>',
        )

        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn(
            "[FAIL] fossDebug: files=2 tests=8 failures=1 errors=1 skipped=1",
            output,
        )

    def test_malformed_xml_is_ignored(self):
        self.write_xml(
            "debug",
            "TEST-broken.xml",
            "<testsuite tests='broken'",
        )
        self.write_xml(
            "debug",
            "TEST-valid.xml",
            '<testsuite tests="2" failures="0" errors="0" skipped="0"/>',
        )

        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("files=1 tests=2", output)

    def test_skipped_tests_do_not_fail_current_report_status(self):
        self.write_xml(
            "debug",
            "TEST-skipped.xml",
            '<testsuite tests="4" failures="0" errors="0" skipped="4"/>',
        )

        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("[PASS] debug:", output)
        self.assertIn("skipped=4", output)

    def test_no_test_xml_reports_no_results(self):
        result, output = self.run_report(self.logs)

        self.assertEqual(result, 0)
        self.assertIn("Test XML: no results found", output)

    def test_test_totals_missing_directory_returns_zero_totals(self):
        totals = report._test_totals(self.root / "absent")

        self.assertEqual(
            totals,
            {
                "files": 0,
                "tests": 0,
                "failures": 0,
                "errors": 0,
                "skipped": 0,
            },
        )


if __name__ == "__main__":
    unittest.main()
