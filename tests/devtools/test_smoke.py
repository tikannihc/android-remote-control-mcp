"""Tests for read-only post-build APK smoke checks."""

import argparse
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import Mock, patch

from devtools import smoke


class SmokeTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.root = Path(self.temp_dir.name)
        self.apk = self.root / "test.apk"

        self.paths_patch = patch.dict(
            smoke.APK_PATHS,
            {"foss": self.apk, "gms": self.apk},
        )
        self.paths_patch.start()
        self.addCleanup(self.paths_patch.stop)
        self.addCleanup(self.temp_dir.cleanup)

        self.aapt_patch = patch.object(
            smoke, "_aapt2", return_value="/test/aapt2"
        )
        self.aapt_patch.start()
        self.addCleanup(self.aapt_patch.stop)

    def make_apk(self, libraries=None):
        with zipfile.ZipFile(self.apk, "w") as archive:
            for name in libraries or (
                "lib/arm64-v8a/libcloudflared.so",
                "lib/arm64-v8a/libngrok_java.so",
            ):
                archive.writestr(name, b"test")

    def aapt_results(self, package=None, resource_output="resources"):
        package = package or (
            "com.danielealbano.androidremotecontrolmcp.foss.debug"
        )
        return [
            Mock(
                returncode=0,
                stdout=f"package: name='{package}' versionCode='1'\n",
                stderr="",
            ),
            Mock(
                returncode=0,
                stdout=resource_output,
                stderr="",
            ),
        ]

    def test_missing_apk_fails_without_running_aapt2(self):
        with patch("devtools.smoke.subprocess.run") as run:
            result = smoke.inspect("foss")

        self.assertFalse(result["ok"])
        self.assertFalse(result["checks"][0][1])
        run.assert_not_called()

    def test_unsupported_variant_fails(self):
        result = smoke.inspect("invalid")
        self.assertFalse(result["ok"])
        self.assertIn("variant", result["checks"][0][0])

    def test_missing_aapt2_fails(self):
        self.make_apk()
        with patch.object(smoke, "_aapt2", return_value=None):
            result = smoke.inspect("foss")

        self.assertFalse(result["ok"])
        self.assertFalse(result["checks"][-1][1])

    def test_package_mismatch_fails(self):
        self.make_apk()
        with patch(
            "devtools.smoke.subprocess.run",
            side_effect=self.aapt_results(package="wrong.package"),
        ):
            result = smoke.inspect("foss")

        self.assertFalse(result["ok"])
        package_check = next(
            check for check in result["checks"]
            if check[0] == "Package metadata"
        )
        self.assertFalse(package_check[1])

    def test_resource_dump_failure_fails(self):
        self.make_apk()
        results = self.aapt_results()
        results[1].returncode = 1
        results[1].stdout = ""

        with patch(
            "devtools.smoke.subprocess.run",
            side_effect=results,
        ):
            result = smoke.inspect("foss")

        self.assertFalse(result["ok"])
        resource_check = next(
            check for check in result["checks"]
            if check[0] == "Resource table"
        )
        self.assertFalse(resource_check[1])

    def test_missing_native_library_fails(self):
        self.make_apk(["lib/arm64-v8a/libcloudflared.so"])
        with patch(
            "devtools.smoke.subprocess.run",
            side_effect=self.aapt_results(),
        ):
            result = smoke.inspect("foss")

        self.assertFalse(result["ok"])
        native_check = next(
            check for check in result["checks"]
            if check[0] == "Project native libraries"
        )
        self.assertFalse(native_check[1])
        self.assertIn("libngrok_java.so", native_check[2])

    def test_corrupt_apk_fails(self):
        self.apk.write_bytes(b"not a zip archive")
        with patch(
            "devtools.smoke.subprocess.run",
            side_effect=self.aapt_results(),
        ):
            result = smoke.inspect("foss")

        self.assertFalse(result["ok"])
        contents_check = next(
            check for check in result["checks"]
            if check[0] == "APK contents"
        )
        self.assertFalse(contents_check[1])

    def test_valid_foss_apk_passes(self):
        self.make_apk()
        with patch(
            "devtools.smoke.subprocess.run",
            side_effect=self.aapt_results(),
        ) as run:
            result = smoke.inspect("foss")

        self.assertTrue(result["ok"])
        self.assertEqual(run.call_count, 2)

    def test_valid_gms_apk_passes(self):
        self.make_apk()
        package = (
            "com.danielealbano.androidremotecontrolmcp.gms.debug"
        )
        with patch(
            "devtools.smoke.subprocess.run",
            side_effect=self.aapt_results(package=package),
        ):
            result = smoke.inspect("gms")

        self.assertTrue(result["ok"])

    def test_run_returns_failure_when_smoke_fails(self):
        args = argparse.Namespace(variant="foss")
        with patch.object(
            smoke, "inspect",
            return_value={
                "ok": False,
                "checks": [("APK exists", False, "missing")],
            },
        ):
            self.assertEqual(smoke.run(args), 1)

    def test_run_returns_success_when_smoke_passes(self):
        args = argparse.Namespace(variant="gms")
        with patch.object(
            smoke, "inspect",
            return_value={
                "ok": True,
                "checks": [("APK exists", True, "present")],
            },
        ):
            self.assertEqual(smoke.run(args), 0)


if __name__ == "__main__":
    unittest.main()
