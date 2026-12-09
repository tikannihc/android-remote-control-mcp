"""Doctor command handler."""

from . import environment


def run(args):
    """Inspect the environment, display checks, and return a status code."""
    result = environment.inspect_environment()

    print("=== ARCMCP Developer Environment ===")

    for check in result["checks"]:
        print(
            f"[{check['status']}] "
            f"{check['name']}: {check['detail']}"
        )

    if result["ok"]:
        print("Environment: PASS")
        return 0

    print("Environment: FAIL")
    return 1
