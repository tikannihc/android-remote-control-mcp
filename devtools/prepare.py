"""Adapter for the existing Termux ARM64 Prepare workflow."""

import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LEGACY_SCRIPT = ROOT / "scripts" / "termux-arm64-prepare.sh"


def run(args):
    """Execute the existing Prepare script without reimplementing it."""
    if not LEGACY_SCRIPT.is_file():
        print(
            f"Prepare script not found: {LEGACY_SCRIPT}",
            file=sys.stderr,
        )
        return 1

    if not os.access(LEGACY_SCRIPT, os.X_OK):
        print(
            f"Prepare script is not executable: {LEGACY_SCRIPT}",
            file=sys.stderr,
        )
        return 1

    try:
        completed = subprocess.run(
            [str(LEGACY_SCRIPT)],
            cwd=str(ROOT),
            check=False,
        )
    except OSError as exc:
        print(f"Unable to execute Prepare script: {exc}", file=sys.stderr)
        return 1

    return completed.returncode
