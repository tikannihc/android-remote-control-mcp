"""Combined read-only preflight inspection."""

from . import android_sdk, environment


def inspect_preflight():
    """Combine environment and Android SDK checks without mutations."""
    env_result = environment.inspect_environment()
    sdk_result = android_sdk.inspect_android_sdk()

    checks = [
        {**check, "source": "environment"}
        for check in env_result["checks"]
    ]
    checks.extend(
        {**check, "source": "android_sdk"}
        for check in sdk_result["checks"]
    )

    ok = bool(env_result["ok"] and sdk_result["ok"])
    needs_prepare = bool(sdk_result["needs_prepare"])

    return {
        "ok": ok,
        "ready": bool(ok and sdk_result["ready"]),
        "needs_prepare": needs_prepare,
        "sdk_root": sdk_result["sdk_root"],
        "checks": checks,
    }


def run(args):
    """Display preflight checks and return a build-gate status."""
    result = inspect_preflight()

    print("=== ARCMCP Preflight ===")
    for check in result["checks"]:
        print(
            f"[{check['status']}] "
            f"[{check['source']}] "
            f"{check['name']}: {check['detail']}"
        )

    if not result["ok"]:
        print("Preflight: FAIL")
        return 1

    if result["needs_prepare"] or not result["ready"]:
        print("Preflight: NEEDS PREPARE")
        return 1

    print("Preflight: READY")
    return 0
