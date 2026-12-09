"""Adapter for the existing Termux ARM64 unit-test workflow."""

import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TEST_SCRIPT = ROOT / "scripts" / "termux-arm64-test.sh"
DEFAULT_TEST_CLASS = (
    "com.danielealbano.androidremotecontrolmcp.services."
    "storage.FileOperationProviderTest"
)


def run(args):
    """Run the existing test script with explicit variant and test filter."""
    variant = getattr(args, "variant", "foss")
    test_class = getattr(args, "test_class", DEFAULT_TEST_CLASS)

    if variant not in ("foss", "gms"):
        print(f"Unsupported test variant: {variant}", file=sys.stderr)
        return 2
    if not TEST_SCRIPT.is_file():
        print(f"Test script not found: {TEST_SCRIPT}", file=sys.stderr)
        return 1
    if not os.access(TEST_SCRIPT, os.X_OK):
        print(f"Test script is not executable: {TEST_SCRIPT}", file=sys.stderr)
        return 1

    env = os.environ.copy()
    env["TEST_VARIANT"] = variant
    env["TEST_CLASS"] = test_class
    print(f"Testing variant: {variant}")
    print(f"Test class: {test_class}")
    try:
        result = subprocess.run([str(TEST_SCRIPT)], cwd=str(ROOT), env=env, check=False)
    except OSError as exc:
        print(f"Unable to execute test script: {exc}", file=sys.stderr)
        return 1
    return result.returncode
