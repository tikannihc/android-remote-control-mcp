"""Command-line interface for the ARCMCP developer toolkit."""

import argparse
import sys


_COMMANDS = (
    ("doctor", "Inspect the local development environment."),
    ("preflight", "Run non-mutating checks before preparation or build."),
    ("prepare", "Prepare the Termux ARM64 build environment."),
    ("build", "Build the selected Android variant."),
    ("test", "Run the selected Android unit tests."),
    ("smoke", "Run post-build smoke checks."),
    ("report", "Show or collect developer workflow reports."),
)


def build_parser():
    """Create the top-level parser and register approved commands."""
    parser = argparse.ArgumentParser(
        prog="dev",
        description="ARCMCP Android Remote Control MCP developer workflow.",
    )
    subparsers = parser.add_subparsers(
        dest="command",
        title="commands",
        metavar="<command>",
    )
    for name, help_text in _COMMANDS:
        command_parser = subparsers.add_parser(
            name, help=help_text, description=help_text
        )
        if name in ("build", "test", "smoke"):
            default_variant = "gms" if name in ("build", "smoke") else "foss"
            command_parser.add_argument(
                "--variant",
                choices=("foss", "gms"),
                default=default_variant,
                help=f"Android distribution variant (default: {default_variant}).",
            )
        if name == "build":
            command_parser.add_argument(
                "--gradle-arg",
                action="append",
                default=[],
                metavar="ARG",
                help=(
                    "Pass an argument to Gradle. Repeat to pass multiple arguments; "
                    "use --gradle-arg=--info for option-like values."
                ),
            )
        if name == "test":
            from .test import DEFAULT_TEST_CLASS
            command_parser.add_argument(
                "--test-class",
                default=DEFAULT_TEST_CLASS,
                help="Fully qualified Gradle test class filter.",
            )
        if name == "report":
            command_parser.add_argument(
                "--limit", type=int, default=5,
                help="Maximum number of recent workflow logs to summarize.",
            )
            command_parser.add_argument(
                "--directory", metavar="PATH",
                help="Workflow report directory (default: Termux report directory).",
            )
    return parser


def _not_implemented(args):
    """Return a safe placeholder until command handlers are implemented."""
    print(
        f"Command '{args.command}' is not implemented yet.",
        file=sys.stderr,
    )
    return 1


def _default_handlers():
    """Build the command handler registry."""
    from .doctor import run as doctor_handler
    from .preflight import run as preflight_handler
    from .prepare import run as prepare_handler
    from .build import run as build_handler
    from .test import run as test_handler
    from .smoke import run as smoke_handler
    from .report import run as report_handler

    handlers = {name: _not_implemented for name, _ in _COMMANDS}
    handlers.update({
        "doctor": doctor_handler,
        "preflight": preflight_handler,
        "prepare": prepare_handler,
        "build": build_handler,
        "test": test_handler,
        "smoke": smoke_handler,
        "report": report_handler,
    })
    return handlers


def dispatch(args, handlers):
    """Dispatch parsed arguments to the matching command handler."""
    handler = handlers.get(args.command)
    if handler is None:
        print(
            f"No handler registered for command '{args.command}'.",
            file=sys.stderr,
        )
        return 1

    result = handler(args)
    return 0 if result is None else result


def main(argv=None, handlers=None):
    """Parse arguments, dispatch a command, and return its exit status."""
    parser = build_parser()
    args = parser.parse_args(argv)

    if args.command is None:
        parser.print_help()
        return 0

    registry = _default_handlers() if handlers is None else handlers

    try:
        return dispatch(args, registry)
    except Exception as exc:
        print(f"Command '{args.command}' failed: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
