"""Read-only inspection of the Android SDK and Termux build tools."""

import os
import shutil
import struct
from pathlib import Path


def _check(name, status, detail):
    return {
        "name": name,
        "status": status,
        "detail": detail,
    }


def _elf_machine(path):
    try:
        with open(path, "rb") as stream:
            header = stream.read(20)

        if len(header) < 20 or header[:4] != b"\x7fELF":
            return None

        endian = {1: "<", 2: ">"}.get(header[5])
        if endian is None:
            return None

        return struct.unpack(endian + "H", header[18:20])[0]
    except (OSError, ValueError, struct.error):
        return None


def inspect_android_sdk(
    *,
    environ=None,
    home=None,
    which=None,
):
    """Inspect SDK binaries without modifying files or directories."""
    env = os.environ if environ is None else environ
    home_dir = Path.home() if home is None else Path(home)
    find_executable = shutil.which if which is None else which

    sdk_value = (
        env.get("ANDROID_SDK_ROOT")
        or env.get("ANDROID_HOME")
        or str(home_dir / "android-sdk")
    )
    sdk = Path(sdk_value)

    bt34 = sdk / "build-tools" / "34.0.4"
    bt36 = sdk / "build-tools" / "36.0.0"

    aidl34 = bt34 / "aidl"
    aidl36 = bt36 / "aidl"
    backup = bt36 / "aidl.x86_64.backup"

    checks = []

    sdk_exists = sdk.is_dir()
    checks.append(_check(
        "sdk_root",
        "PASS" if sdk_exists else "FAIL",
        f"SDK directory: {sdk}",
    ))

    machine34 = _elf_machine(aidl34)
    aidl34_ok = machine34 == 183
    checks.append(_check(
        "aidl_34",
        "PASS" if aidl34_ok else "FAIL",
        f"ELF machine: {machine34}; required 183.",
    ))

    aidl36_status = "FAIL"
    aidl36_detail = "AIDL 36.0.0 is missing."
    needs_prepare = False

    if aidl36.is_symlink():
        try:
            target = aidl36.resolve(strict=True)
            expected = aidl34.resolve(strict=True)
            backup_exists = backup.is_file()

            if target == expected and backup_exists and aidl34_ok:
                aidl36_status = "PASS"
                aidl36_detail = (
                    "Symlink points to AIDL 34.0.4; original backup exists."
                )
            elif target != expected:
                aidl36_detail = f"Unexpected symlink target: {target}"
            elif not backup_exists:
                aidl36_detail = "AIDL symlink exists but original backup is missing."
            else:
                aidl36_detail = "AIDL 34.0.4 is not valid ARM64."
        except OSError as exc:
            aidl36_detail = f"Cannot resolve AIDL symlink: {exc}"

    elif aidl36.is_file():
        machine36 = _elf_machine(aidl36)

        if machine36 == 183:
            aidl36_status = "PASS"
            aidl36_detail = "AIDL 36.0.0 is already AArch64."
        elif machine36 == 62:
            if backup.exists():
                aidl36_detail = (
                    "Original backup already exists; refusing preparation."
                )
            else:
                aidl36_status = "ACTION_REQUIRED"
                aidl36_detail = (
                    "Original AIDL is x86_64; preparation workaround required."
                )
                needs_prepare = True
        else:
            aidl36_detail = f"Unsupported ELF machine: {machine36}"

    checks.append(_check(
        "aidl_36", aidl36_status, aidl36_detail
    ))

    aapt2_path = find_executable("aapt2")
    aapt2_ok = False
    aapt2_detail = "Termux aapt2 was not found in PATH."

    if aapt2_path:
        machine = _elf_machine(aapt2_path)
        aapt2_ok = machine == 183
        aapt2_detail = (
            f"Found {aapt2_path}; ELF machine: {machine}; required 183."
        )

    checks.append(_check(
        "aapt2",
        "PASS" if aapt2_ok else "FAIL",
        aapt2_detail,
    ))

    ok = all(item["status"] != "FAIL" for item in checks)
    ready = ok and not needs_prepare

    return {
        "ok": ok,
        "ready": ready,
        "needs_prepare": needs_prepare,
        "sdk_root": str(sdk),
        "checks": checks,
    }
