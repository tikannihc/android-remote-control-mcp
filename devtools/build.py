"""Adapter for the Termux ARM64 native build and Gradle packaging workflow."""

import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from . import preflight

ROOT = Path(__file__).resolve().parent.parent
GRADLE_GATEWAY = ROOT / "scripts" / "termux-arm64-gradle.sh"
CLOUDFLARED_BUILDER = ROOT / "scripts" / "termux-arm64-cloudflared.sh"

TASKS = {
    "foss": ":app:assembleFossDebug",
    "gms": ":app:assembleGmsDebug",
}


def _remove_empty_directory(path):
    """Remove only an empty temporary directory created by this adapter."""
    try:
        path.rmdir()
    except OSError:
        pass


def run(args):
    """Build Cloudflared for Termux ARM64, then package the selected variant."""
    variant = getattr(args, "variant", "gms")
    task = TASKS.get(variant)

    if task is None:
        print(f"Unsupported build variant: {variant}", file=sys.stderr)
        return 2

    if not GRADLE_GATEWAY.is_file():
        print(f"Gradle gateway not found: {GRADLE_GATEWAY}", file=sys.stderr)
        return 1

    if not os.access(GRADLE_GATEWAY, os.X_OK):
        print(
            f"Gradle gateway is not executable: {GRADLE_GATEWAY}",
            file=sys.stderr,
        )
        return 1

    if not CLOUDFLARED_BUILDER.is_file():
        print(
            f"Cloudflared builder not found: {CLOUDFLARED_BUILDER}",
            file=sys.stderr,
        )
        return 1

    if not os.access(CLOUDFLARED_BUILDER, os.X_OK):
        print(
            f"Cloudflared builder is not executable: {CLOUDFLARED_BUILDER}",
            file=sys.stderr,
        )
        return 1

    result = preflight.inspect_preflight()

    if not result["ready"]:
        print("Build blocked: preflight is not READY.", file=sys.stderr)

        for check in result["checks"]:
            if check["status"] != "PASS":
                print(
                    f"[{check['status']}] {check['name']}: "
                    f"{check['detail']}",
                    file=sys.stderr,
                )

        if result["needs_prepare"]:
            print(
                "Preparation is required. Run 'dev prepare' explicitly.",
                file=sys.stderr,
            )

        return 1

    gradle_args = getattr(args, "gradle_arg", None) or []
    if any(
        arg == "-PcloudflaredBinary" or arg.startswith("-PcloudflaredBinary=")
        for arg in gradle_args
    ):
        print(
            "Do not override -PcloudflaredBinary; the Termux builder owns this input.",
            file=sys.stderr,
        )
        return 2

    sdk_root = result["sdk_root"]
    env = os.environ.copy()
    env["ANDROID_SDK_ROOT"] = sdk_root
    env["ANDROID_HOME"] = sdk_root

    try:
        output_dir = Path(tempfile.mkdtemp(prefix="arcmcp-cloudflared-"))
    except OSError as exc:
        print(f"Unable to create temporary Cloudflared output directory: {exc}",
              file=sys.stderr)
        return 1

    binary_path = output_dir / "libcloudflared.so"
    builder_command = [
        str(CLOUDFLARED_BUILDER),
        "--output",
        str(binary_path),
    ]

    print(f"Building Cloudflared for Termux ARM64: {binary_path}")
    try:
        builder_result = subprocess.run(
            builder_command,
            cwd=str(ROOT),
            env=env,
            check=False,
        )
    except OSError as exc:
        print(f"Unable to execute Cloudflared builder: {exc}", file=sys.stderr)
        _remove_empty_directory(output_dir)
        return 1

    if builder_result.returncode != 0:
        print(
            f"Cloudflared builder failed with exit code {builder_result.returncode}.",
            file=sys.stderr,
        )
        if binary_path.exists() or any(output_dir.iterdir()):
            print(f"Build artifacts retained for diagnosis: {output_dir}")
        else:
            _remove_empty_directory(output_dir)
        return builder_result.returncode

    if not binary_path.is_file() or not os.access(binary_path, os.X_OK):
        print(
            f"Cloudflared builder did not produce an executable binary: {binary_path}",
            file=sys.stderr,
        )
        if any(output_dir.iterdir()):
            print(f"Unexpected build artifacts retained for diagnosis: {output_dir}")
        else:
            _remove_empty_directory(output_dir)
        return 1

    print(f"Building variant: {variant}")
    print(f"Gradle task: {task}")
    print(f"Android SDK: {sdk_root}")

    gradle_command = [
        str(GRADLE_GATEWAY),
        "--no-daemon",
        *gradle_args,
        f"-PcloudflaredBinary={binary_path}",
        task,
    ]

    try:
        completed = subprocess.run(
            gradle_command,
            cwd=str(ROOT),
            env=env,
            check=False,
        )
    except OSError as exc:
        print(f"Unable to execute Gradle gateway: {exc}", file=sys.stderr)
        print(f"Cloudflared artifact retained for diagnosis: {binary_path}")
        return 1

    if completed.returncode == 0:
        try:
            shutil.rmtree(output_dir)
        except OSError as exc:
            print(
                f"WARNING: Could not remove temporary Cloudflared output "
                f"directory {output_dir}: {exc}",
                file=sys.stderr,
            )
    else:
        print(f"Cloudflared artifact retained for diagnosis: {binary_path}")

    return completed.returncode
