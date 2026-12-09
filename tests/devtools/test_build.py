"""Tests for the Termux ARM64 native build adapter."""

import argparse
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from devtools import build


class BuildAdapterTests(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        root = Path(self.temp_dir.name)

        self.gateway = root / "termux-arm64-gradle.sh"
        self.gateway.write_text("#!/bin/sh\n")
        self.gateway.chmod(0o700)

        self.builder = root / "termux-arm64-cloudflared.sh"
        self.builder.write_text("#!/bin/sh\n")
        self.builder.chmod(0o700)

        self.gateway_patch = patch.object(build, "GRADLE_GATEWAY", self.gateway)
        self.gateway_patch.start()
        self.addCleanup(self.gateway_patch.stop)

        self.builder_patch = patch.object(
            build, "CLOUDFLARED_BUILDER", self.builder
        )
        self.builder_patch.start()
        self.addCleanup(self.builder_patch.stop)

        self.root_patch = patch.object(build, "ROOT", root)
        self.root_patch.start()
        self.addCleanup(self.root_patch.stop)

        self.output_dir = root / "native-output"

        def create_output_dir(prefix):
            self.output_dir.mkdir()
            return str(self.output_dir)

        self.tempdir_patch = patch.object(
            build.tempfile, "mkdtemp", side_effect=create_output_dir
        )
        self.tempdir_patch.start()
        self.addCleanup(self.tempdir_patch.stop)

        self.preflight_result = {
            "ok": True,
            "ready": True,
            "needs_prepare": False,
            "sdk_root": "/test/android-sdk",
            "checks": [],
        }
        self.preflight_patch = patch.object(
            build.preflight,
            "inspect_preflight",
            return_value=self.preflight_result,
        )
        self.preflight_patch.start()
        self.addCleanup(self.preflight_patch.stop)
        self.addCleanup(self.temp_dir.cleanup)

        self.calls = []
        self.builder_returncode = 0
        self.gradle_returncode = 0
        self.create_binary = True

    def fake_run(self, command, **kwargs):
        self.calls.append((command, kwargs))
        if command[0] == str(self.builder):
            output = Path(command[2])
            if self.create_binary:
                output.write_bytes(b"validated-cloudflared-test-binary")
                output.chmod(0o755)
            return Mock(returncode=self.builder_returncode)
        if command[0] == str(self.gateway):
            return Mock(returncode=self.gradle_returncode)
        raise AssertionError(f"Unexpected executable: {command[0]}")

    @patch("devtools.build.subprocess.run")
    def test_default_variant_builds_gms_and_passes_verified_binary(self, run):
        run.side_effect = self.fake_run

        result = build.run(argparse.Namespace())

        self.assertEqual(result, 0)
        self.assertEqual(len(self.calls), 2)
        builder_command, builder_kwargs = self.calls[0]
        gradle_command, gradle_kwargs = self.calls[1]

        self.assertEqual(
            builder_command[:2],
            [str(self.builder), "--output"],
        )
        binary_path = Path(builder_command[2])
        self.assertTrue(binary_path.is_absolute())
        self.assertEqual(builder_kwargs["cwd"], str(build.ROOT))
        self.assertFalse(builder_kwargs["check"])

        self.assertEqual(
            gradle_command[:2],
            [str(self.gateway), "--no-daemon"],
        )
        self.assertIn(
            f"-PcloudflaredBinary={binary_path}",
            gradle_command,
        )
        self.assertEqual(gradle_command[-1], ":app:assembleGmsDebug")
        self.assertEqual(gradle_kwargs["cwd"], str(build.ROOT))
        self.assertFalse(gradle_kwargs["check"])
        self.assertEqual(
            gradle_kwargs["env"]["ANDROID_SDK_ROOT"],
            "/test/android-sdk",
        )
        self.assertEqual(
            gradle_kwargs["env"]["ANDROID_HOME"],
            "/test/android-sdk",
        )
        self.assertFalse(self.output_dir.exists())

    @patch("devtools.build.subprocess.run")
    def test_foss_variant_builds_foss_debug(self, run):
        run.side_effect = self.fake_run

        result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 0)
        self.assertEqual(
            self.calls[1][0][-1],
            ":app:assembleFossDebug",
        )

    def test_preflight_not_ready_blocks_builder_and_gradle(self):
        self.preflight_result["ready"] = False
        self.preflight_result["needs_prepare"] = True
        self.preflight_result["checks"] = [
            {
                "name": "aidl_36",
                "status": "ACTION_REQUIRED",
                "detail": "Preparation required.",
            }
        ]

        with patch("devtools.build.subprocess.run") as run:
            result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_preflight_failure_blocks_builder_and_gradle(self):
        self.preflight_result["ok"] = False
        self.preflight_result["ready"] = False
        self.preflight_result["checks"] = [
            {
                "name": "sdk_root",
                "status": "FAIL",
                "detail": "SDK directory missing.",
            }
        ]

        with patch("devtools.build.subprocess.run") as run:
            result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_desktop_preflight_blocks_native_builder(self):
        self.preflight_result["ok"] = False
        self.preflight_result["ready"] = False
        self.preflight_result["checks"] = [
            {
                "name": "platform",
                "status": "FAIL",
                "detail": "Desktop Linux is not the Termux ARM64 build environment.",
            }
        ]

        with patch("devtools.build.subprocess.run") as run:
            result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_missing_gateway_does_not_execute_builder(self):
        self.gateway.unlink()

        with patch("devtools.build.subprocess.run") as run:
            result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_non_executable_gateway_does_not_execute_builder(self):
        self.gateway.chmod(0o600)

        with patch("devtools.build.subprocess.run") as run:
            result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_missing_builder_does_not_execute(self):
        self.builder.unlink()

        with patch("devtools.build.subprocess.run") as run:
            result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        run.assert_not_called()

    def test_non_executable_builder_does_not_execute(self):
        self.builder.chmod(0o600)

        with patch("devtools.build.subprocess.run") as run:
            result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        run.assert_not_called()

    @patch("devtools.build.subprocess.run")
    def test_builder_failure_propagates_and_blocks_gradle(self, run):
        self.builder_returncode = 17
        self.create_binary = False
        run.side_effect = self.fake_run

        result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 17)
        self.assertEqual(len(self.calls), 1)
        self.assertFalse(self.output_dir.exists())

    @patch("devtools.build.subprocess.run")
    def test_builder_success_without_output_blocks_gradle(self, run):
        self.create_binary = False
        run.side_effect = self.fake_run

        result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        self.assertEqual(len(self.calls), 1)
        self.assertFalse(self.output_dir.exists())

    @patch("devtools.build.subprocess.run")
    def test_preserves_gradle_failure_and_retains_native_artifact(self, run):
        self.gradle_returncode = 17
        run.side_effect = self.fake_run

        result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 17)
        self.assertTrue((self.output_dir / "libcloudflared.so").is_file())

    @patch("devtools.build.subprocess.run")
    def test_rejects_user_override_of_cloudflared_binary_property(self, run):
        args = argparse.Namespace(
            variant="foss",
            gradle_arg=["-PcloudflaredBinary=/unverified/binary"],
        )

        result = build.run(args)

        self.assertEqual(result, 2)
        run.assert_not_called()

    @patch(
        "devtools.build.subprocess.run",
        side_effect=OSError("execution unavailable"),
    )
    def test_builder_os_error_returns_failure(self, run):
        result = build.run(argparse.Namespace(variant="foss"))

        self.assertEqual(result, 1)
        run.assert_called_once()
        self.assertFalse(self.output_dir.exists())


if __name__ == "__main__":
    unittest.main()
