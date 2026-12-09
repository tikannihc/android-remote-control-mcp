"""CLI integration tests for Prepare."""

import contextlib
import io
import unittest
from unittest.mock import patch

from devtools import cli


class PrepareCommandTests(unittest.TestCase):

    def test_default_cli_registers_prepare_handler(self):
        handlers = cli._default_handlers()
        self.assertIsNot(handlers["prepare"], cli._not_implemented)

    def test_prepare_dispatches_to_adapter(self):
        with patch(
            "devtools.prepare.run", return_value=0
        ) as handler:
            result = cli.main(["prepare"])
        self.assertEqual(result, 0)
        handler.assert_called_once()

    def test_prepare_preserves_failure_exit_code(self):
        with patch("devtools.prepare.run", return_value=7):
            result = cli.main(["prepare"])
        self.assertEqual(result, 7)

    def test_prepare_help_exits_zero(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            with self.assertRaises(SystemExit) as raised:
                cli.main(["prepare", "--help"])
        self.assertEqual(raised.exception.code, 0)
        self.assertIn("Prepare", output.getvalue())


if __name__ == "__main__":
    unittest.main()
