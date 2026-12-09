"""Read-only post-build APK smoke checks."""

import os
import shutil
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APK_PATHS = {
    "foss": ROOT / "app/build/outputs/apk/foss/debug/app-foss-debug.apk",
    "gms": ROOT / "app/build/outputs/apk/gms/debug/app-gms-debug.apk",
}
EXPECTED_PACKAGES = {
    "foss": "com.danielealbano.androidremotecontrolmcp.foss.debug",
    "gms": "com.danielealbano.androidremotecontrolmcp.gms.debug",
}
REQUIRED_NATIVE = ("libcloudflared.so", "libngrok_java.so")


def _aapt2():
    return os.environ.get("AAPT2") or shutil.which("aapt2")


def inspect(variant):
    """Inspect one APK without installing or modifying it."""
    if variant not in APK_PATHS:
        return {
            "ok": False,
            "checks": [("variant", False, f"unsupported: {variant}")],
        }

    apk = APK_PATHS[variant]
    checks = [("APK exists", apk.is_file(), str(apk))]
    if not apk.is_file():
        return {"ok": False, "checks": checks}

    tool = _aapt2()
    checks.append((
        "AAPT2 available",
        bool(tool),
        tool or "aapt2 not found on PATH or AAPT2",
    ))
    if not tool:
        return {"ok": False, "checks": checks}

    try:
        badging = subprocess.run(
            [tool, "dump", "badging", str(apk)],
            cwd=str(ROOT),
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=False,
        )
        package_line = next(
            (
                line for line in badging.stdout.splitlines()
                if line.startswith("package:")
            ),
            "",
        )
        expected = EXPECTED_PACKAGES[variant]
        checks.append((
            "Package metadata",
            badging.returncode == 0 and f"name='{expected}'" in package_line,
            package_line or badging.stderr.strip()[:300],
        ))

        resources = subprocess.run(
            [tool, "dump", "resources", str(apk)],
            cwd=str(ROOT),
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=False,
        )
        checks.append((
            "Resource table",
            resources.returncode == 0 and bool(resources.stdout.strip()),
            f"exit={resources.returncode}; output_bytes={len(resources.stdout)}",
        ))
    except OSError as exc:
        checks.append(("AAPT2 execution", False, str(exc)))
        return {"ok": False, "checks": checks}

    try:
        with zipfile.ZipFile(apk) as archive:
            names = set(archive.namelist())
        missing = [
            name for name in REQUIRED_NATIVE
            if not any(entry.endswith("/" + name) for entry in names)
        ]
        checks.append((
            "Project native libraries",
            not missing,
            "all present" if not missing else "missing: " + ", ".join(missing),
        ))
    except (OSError, zipfile.BadZipFile) as exc:
        checks.append(("APK contents", False, str(exc)))

    return {"ok": all(item[1] for item in checks), "checks": checks}


def run(args):
    """Run smoke checks for the selected APK variant."""
    variant = getattr(args, "variant", "gms")
    result = inspect(variant)
    print(f"=== ARCMCP Smoke Check ({variant}) ===")
    for label, ok, detail in result["checks"]:
        print(f"[{'PASS' if ok else 'FAIL'}] {label}: {detail}")
    print("Smoke: PASS" if result["ok"] else "Smoke: FAIL")
    return 0 if result["ok"] else 1
