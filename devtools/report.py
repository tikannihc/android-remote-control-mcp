"""Read-only summary of existing developer workflow reports."""

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_REPORT_DIR = Path.home() / ".local/state/arcmcp/reports"
DEFAULT_TEST_RESULTS = ROOT / "app/build/test-results"


def _test_totals(directory):
    totals = {"files": 0, "tests": 0, "failures": 0, "errors": 0, "skipped": 0}
    if not directory.is_dir():
        return totals
    for path in directory.glob("TEST-*.xml"):
        try:
            root = ET.parse(path).getroot()
            totals["files"] += 1
            for key in ("tests", "failures", "errors", "skipped"):
                totals[key] += int(root.get(key, 0))
        except (ET.ParseError, OSError, ValueError):
            continue
    return totals


def _latest_logs(directory, limit):
    if not directory.is_dir():
        return []
    paths = [
        p for p in directory.iterdir()
        if p.is_file() and p.suffix == ".log"
    ]
    return sorted(paths, key=lambda p: p.stat().st_mtime, reverse=True)[:limit]


def _log_outcome(text):
    exit_match = re.findall(r"EXIT_CODE=(\d+)", text)
    if exit_match:
        return "PASS" if exit_match[-1] == "0" else "FAIL"

    if re.search(r"\bBUILD SUCCESSFUL\b", text):
        return "PASS"
    if re.search(r"\bBUILD FAILED\b", text):
        return "FAIL"
    if "KeyboardInterrupt" in text:
        return "INTERRUPTED"
    return "UNKNOWN"


def run(args):
    report_dir = Path(getattr(args, "directory", None) or DEFAULT_REPORT_DIR).expanduser()
    limit = getattr(args, "limit", 5)
    if limit < 1:
        print("--limit must be at least 1", file=sys.stderr)
        return 2

    print("=== ARCMCP Developer Report ===")
    print(f"Report directory: {report_dir}")
    logs = _latest_logs(report_dir, limit)
    if not logs:
        print("Workflow logs: none found")
    for path in logs:
        try:
            text = path.read_text(errors="replace")
        except OSError:
            print(f"[UNREADABLE] {path.name}")
            continue
        outcome = _log_outcome(text)
        print(f"[{outcome}] {path.name}")

    print(f"Test result directory: {DEFAULT_TEST_RESULTS}")
    found = False
    for directory in sorted(DEFAULT_TEST_RESULTS.glob("*")) if DEFAULT_TEST_RESULTS.exists() else []:
        if not directory.is_dir():
            continue
        totals = _test_totals(directory)
        if totals["files"]:
            found = True
            status = "PASS" if not totals["failures"] and not totals["errors"] else "FAIL"
            print(
                f"[{status}] {directory.name}: files={totals['files']} "
                f"tests={totals['tests']} failures={totals['failures']} "
                f"errors={totals['errors']} skipped={totals['skipped']}"
            )
    if not found:
        print("Test XML: no results found")
    return 0


if __name__ == "__main__":
    raise SystemExit(run(type("Args", (), {})()))
