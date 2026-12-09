"""CLI integration tests for Build."""

import contextlib
import io
import unittest
from unittest.mock import patch

from devtools import cli


class BuildCommandTests(unittest.TestCase):
    def test_default_cli_registers_build_handler(self):
        self.assertIsNot(
            cli._default_handlers()["build"], cli._not_implemented
        )

    def test_build_defaults_to_gms(self):
        args = cli.build_parser().parse_args(["build"])
        self.assertEqual(args.variant, "gms")

    def test_build_accepts_gms_variant(self):
        args = cli.build_parser().parse_args(["build", "--variant", "gms"])
        self.assertEqual(args.variant, "gms")

    def test_invalid_variant_is_rejected(self):
        with self.assertRaises(SystemExit) as raised:
            cli.build_parser().parse_args(["build", "--variant", "invalid"])
        self.assertEqual(raised.exception.code, 2)

    def test_build_accepts_gradle_arguments(self):
        args = cli.build_parser().parse_args([
            "build",
            "--variant", "foss",
            "--gradle-arg=--info",
            "--gradle-arg=--stacktrace",
        ])
        self.assertEqual(args.gradle_arg, ["--info", "--stacktrace"])

    def test_build_dispatches_to_adapter(self):
        with patch("devtools.build.run", return_value=0) as handler:
            result = cli.main(["build", "--variant", "gms"])
        self.assertEqual(result, 0)
        handler.assert_called_once()
        self.assertEqual(handler.call_args.args[0].variant, "gms")

    def test_build_preserves_failure_exit_code(self):
        with patch("devtools.build.run", return_value=17):
            self.assertEqual(cli.main(["build"]), 17)

    def test_build_help_exits_zero(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            with self.assertRaises(SystemExit) as raised:
                cli.main(["build", "--help"])
        self.assertEqual(raised.exception.code, 0)
        self.assertIn("--variant", output.getvalue())
        self.assertIn("--gradle-arg", output.getvalue())


if __name__ == "__main__":
    unittest.main()
