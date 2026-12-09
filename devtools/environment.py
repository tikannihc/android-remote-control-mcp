"""Read-only inspection of the local Termux development environment."""

import os
import platform
import shutil


TERMUX_PREFIX = "/data/data/com.termux/files/usr"


def _check(name, passed, detail):
    return {
        "name": name,
        "status": "PASS" if passed else "FAIL",
        "detail": detail,
    }


def inspect_environment(
    *,
    environ=None,
    system=None,
    machine=None,
    which=None,
    is_executable=None,
):
    """Inspect required tools and paths without changing the environment."""
    env = os.environ if environ is None else environ
    detected_system = os.uname().sysname if system is None else system
    detected_machine = platform.machine() if machine is None else machine
    find_executable = shutil.which if which is None else which

    if is_executable is None:
        def executable_file(path):
            return os.path.isfile(path) and os.access(path, os.X_OK)
    else:
        executable_file = is_executable

    checks = []

    checks.append(_check(
        "system",
        detected_system == "Linux",
        f"Detected {detected_system}; required Linux.",
    ))
    checks.append(_check(
        "machine",
        detected_machine == "aarch64",
        f"Detected {detected_machine}; required aarch64.",
    ))

    prefix = env.get("PREFIX", "")
    checks.append(_check(
        "prefix",
        prefix == TERMUX_PREFIX,
        f"Detected {prefix or 'unset'}; required {TERMUX_PREFIX}.",
    ))

    for command in ("python3", "mvn", "jar"):
        path = find_executable(command)
        checks.append(_check(
            command,
            bool(path),
            f"Found at {path}." if path else f"{command} not found in PATH.",
        ))

    jdk_home = env.get("JAVA_17_HOME") or os.path.join(
        prefix or TERMUX_PREFIX,
        "lib",
        "jvm",
        "java-17-openjdk",
    )

    for tool in ("java", "javac"):
        path = os.path.join(jdk_home, "bin", tool)
        exists = executable_file(path)
        checks.append(_check(
            f"jdk17_{tool}",
            exists,
            f"Executable found at {path}."
            if exists else f"Executable not found at {path}.",
        ))

    return {
        "ok": all(item["status"] == "PASS" for item in checks),
        "checks": checks,
    }
