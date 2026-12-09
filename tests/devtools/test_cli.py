import contextlib
import io
import unittest
from argparse import Namespace
from unittest.mock import Mock, patch

from devtools import cli

build_parser = cli.build_parser


EXPECTED_COMMANDS = (
    "doctor",
    "preflight",
    "prepare",
    "build",
    "test",
    "smoke",
    "report",
)


class DeveloperCliParserTests(unittest.TestCase):
    def test_registers_all_approved_commands(self):
        parser = build_parser()
        subparsers = next(
            action for action in parser._actions
            if action.dest == "command"
        )
        self.assertEqual(tuple(subparsers.choices), EXPECTED_COMMANDS)

    def test_each_approved_command_parses(self):
        parser = build_parser()
        for command in EXPECTED_COMMANDS:
            with self.subTest(command=command):
                args = parser.parse_args([command])
                self.assertEqual(args.command, command)

    def test_help_lists_all_commands(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            with self.assertRaises(SystemExit) as raised:
                build_parser().parse_args(["--help"])
        self.assertEqual(raised.exception.code, 0)
        for command in EXPECTED_COMMANDS:
            self.assertIn(command, output.getvalue())

    def test_unknown_command_exits_two(self):
        with self.assertRaises(SystemExit) as raised:
            build_parser().parse_args(["unknown-command"])
        self.assertEqual(raised.exception.code, 2)

    def test_command_help_exits_zero(self):
        for command in EXPECTED_COMMANDS:
            with self.subTest(command=command):
                with self.assertRaises(SystemExit) as raised:
                    build_parser().parse_args([command, "--help"])
                self.assertEqual(raised.exception.code, 0)


class DeveloperCliDispatchTests(unittest.TestCase):
    def test_dispatches_each_command_once(self):
        for command in EXPECTED_COMMANDS:
            with self.subTest(command=command):
                handler = Mock(return_value=0)
                result = cli.dispatch(
                    Namespace(command=command),
                    {command: handler},
                )
                self.assertEqual(result, 0)
                handler.assert_called_once()

    def test_forwards_parsed_arguments(self):
        args = Namespace(command="build", target="foss", extra=["--stacktrace"])
        handler = Mock(return_value=0)

        cli.dispatch(args, {"build": handler})

        handler.assert_called_once_with(args)

    def test_missing_handler_returns_failure(self):
        error = io.StringIO()
        with contextlib.redirect_stderr(error):
            result = cli.dispatch(Namespace(command="doctor"), {})

        self.assertEqual(result, 1)
        self.assertIn("doctor", error.getvalue())

    def test_none_handler_result_means_success(self):
        handler = Mock(return_value=None)
        result = cli.dispatch(Namespace(command="doctor"), {"doctor": handler})
        self.assertEqual(result, 0)

    def test_nonzero_handler_result_is_preserved(self):
        handler = Mock(return_value=7)
        result = cli.dispatch(Namespace(command="test"), {"test": handler})
        self.assertEqual(result, 7)


class DeveloperCliMainTests(unittest.TestCase):
    def test_no_command_displays_help_and_returns_zero(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            result = cli.main([], handlers={})

        self.assertEqual(result, 0)
        self.assertIn("doctor", output.getvalue())

    def test_main_dispatches_handler(self):
        handler = Mock(return_value=0)
        result = cli.main(["doctor"], handlers={"doctor": handler})

        self.assertEqual(result, 0)
        handler.assert_called_once()
        self.assertEqual(handler.call_args.args[0].command, "doctor")

    def test_main_propagates_handler_failure(self):
        handler = Mock(return_value=9)
        result = cli.main(["test"], handlers={"test": handler})
        self.assertEqual(result, 9)

    def test_main_handles_handler_exception(self):
        handler = Mock(side_effect=RuntimeError("controlled failure"))
        error = io.StringIO()

        with contextlib.redirect_stderr(error):
            result = cli.main(["doctor"], handlers={"doctor": handler})

        self.assertEqual(result, 1)
        self.assertIn("controlled failure", error.getvalue())


class DoctorIntegrationTests(unittest.TestCase):
    def test_doctor_passes_and_displays_environment_checks(self):
        inspection = {
            "ok": True,
            "checks": [
                {"name": "system", "status": "PASS", "detail": "Linux"},
                {"name": "machine", "status": "PASS", "detail": "aarch64"},
            ],
        }
        output = io.StringIO()

        with patch(
            "devtools.environment.inspect_environment",
            return_value=inspection,
        ):
            with contextlib.redirect_stdout(output):
                result = cli.main(["doctor"])

        self.assertEqual(result, 0)
        self.assertIn("system", output.getvalue())
        self.assertIn("PASS", output.getvalue())

    def test_doctor_failure_returns_one_and_displays_failed_check(self):
        inspection = {
            "ok": False,
            "checks": [
                {"name": "system", "status": "PASS", "detail": "Linux"},
                {
                    "name": "machine",
                    "status": "FAIL",
                    "detail": "Detected x86_64; required aarch64.",
                },
            ],
        }
        output = io.StringIO()

        with patch(
            "devtools.environment.inspect_environment",
            return_value=inspection,
        ):
            with contextlib.redirect_stdout(output):
                result = cli.main(["doctor"])

        self.assertEqual(result, 1)
        self.assertIn("machine", output.getvalue())
        self.assertIn("FAIL", output.getvalue())

    def test_doctor_uses_environment_inspector(self):
        inspection = {
            "ok": True,
            "checks": [
                {"name": "python3", "status": "PASS", "detail": "Found"},
            ],
        }

        with patch(
            "devtools.environment.inspect_environment",
            return_value=inspection,
        ) as inspector:
            cli.main(["doctor"])

        inspector.assert_called_once_with()



if __name__ == "__main__":
    unittest.main()
