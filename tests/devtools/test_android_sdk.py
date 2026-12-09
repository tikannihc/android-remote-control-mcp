"""Tests for read-only Android SDK inspection."""

import struct
import tempfile
import unittest
from pathlib import Path

from devtools.android_sdk import inspect_android_sdk


class AndroidSDKInspectionTests(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.sdk = self.root / "android-sdk"
        self.bt34 = self.sdk / "build-tools" / "34.0.4"
        self.bt36 = self.sdk / "build-tools" / "36.0.0"
        self.bt34.mkdir(parents=True)
        self.bt36.mkdir(parents=True)

        self.aidl34 = self.bt34 / "aidl"
        self.aidl36 = self.bt36 / "aidl"
        self.backup = self.bt36 / "aidl.x86_64.backup"

        self.write_elf(self.aidl34, 183)
        self.write_elf(self.aidl36, 183)

        self.aapt2 = self.root / "aapt2"
        self.write_elf(self.aapt2, 183)

    def tearDown(self):
        self.temp.cleanup()

    @staticmethod
    def write_elf(path, machine):
        header = (
            b"\x7fELF"
            + bytes([2, 1, 1, 0, 0])
            + bytes(7)
            + struct.pack("<HH", 2, machine)
        )
        path.write_bytes(header)
        path.chmod(0o755)

    def inspect(self, environ=None, which=None):
        return inspect_android_sdk(
            environ=environ or {},
            home=str(self.root),
            which=which or (
                lambda name: str(self.aapt2)
                if name == "aapt2" else None
            ),
        )

    def check(self, result, name):
        return next(item for item in result["checks"]
                    if item["name"] == name)

    def test_uses_android_sdk_root_first(self):
        other = self.root / "preferred-sdk"
        result = self.inspect({
            "ANDROID_SDK_ROOT": str(other),
            "ANDROID_HOME": str(self.sdk),
        })
        self.assertEqual(result["sdk_root"], str(other))

    def test_uses_android_home_when_root_unset(self):
        result = self.inspect({"ANDROID_HOME": str(self.sdk)})
        self.assertEqual(result["sdk_root"], str(self.sdk))

    def test_falls_back_to_home_android_sdk(self):
        result = self.inspect()
        self.assertEqual(result["sdk_root"], str(self.sdk))

    def test_aidl34_must_be_aarch64(self):
        self.write_elf(self.aidl34, 62)
        result = self.inspect()
        self.assertEqual(
            self.check(result, "aidl_34")["status"], "FAIL"
        )

    def test_aidl36_arm64_is_ready(self):
        result = self.inspect()
        self.assertTrue(result["ok"])
        self.assertTrue(result["ready"])
        self.assertFalse(result["needs_prepare"])

    def test_aidl36_x86_64_without_backup_needs_prepare(self):
        self.write_elf(self.aidl36, 62)
        result = self.inspect()
        self.assertTrue(result["ok"])
        self.assertFalse(result["ready"])
        self.assertTrue(result["needs_prepare"])
        self.assertEqual(
            self.check(result, "aidl_36")["status"],
            "ACTION_REQUIRED",
        )

    def test_aidl36_x86_64_with_existing_backup_fails(self):
        self.write_elf(self.aidl36, 62)
        self.write_elf(self.backup, 62)
        result = self.inspect()
        self.assertFalse(result["ok"])
        self.assertEqual(
            self.check(result, "aidl_36")["status"], "FAIL"
        )

    def test_aidl36_valid_symlink_and_backup_pass(self):
        self.write_elf(self.backup, 62)
        self.aidl36.unlink()
        self.aidl36.symlink_to(self.aidl34)
        result = self.inspect()
        self.assertTrue(result["ready"])

    def test_aidl36_symlink_without_backup_fails(self):
        self.aidl36.unlink()
        self.aidl36.symlink_to(self.aidl34)
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_aidl36_symlink_to_wrong_target_fails(self):
        wrong = self.root / "wrong-aidl"
        self.write_elf(wrong, 183)
        self.write_elf(self.backup, 62)
        self.aidl36.unlink()
        self.aidl36.symlink_to(wrong)
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_missing_aapt2_fails(self):
        result = self.inspect(which=lambda name: None)
        self.assertFalse(result["ok"])
        self.assertEqual(
            self.check(result, "aapt2")["status"], "FAIL"
        )

    def test_aapt2_wrong_architecture_fails(self):
        self.write_elf(self.aapt2, 62)
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_malformed_aapt2_fails(self):
        self.aapt2.write_bytes(b"not an ELF binary")
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_inspection_does_not_modify_sdk_files(self):
        before = {
            str(path.relative_to(self.sdk)): (
                path.is_symlink(),
                path.read_bytes() if path.is_file() else None,
                str(path.resolve()) if path.is_symlink() else None,
            )
            for path in self.sdk.rglob("*")
        }

        self.inspect()

        after = {
            str(path.relative_to(self.sdk)): (
                path.is_symlink(),
                path.read_bytes() if path.is_file() else None,
                str(path.resolve()) if path.is_symlink() else None,
            )
            for path in self.sdk.rglob("*")
        }
        self.assertEqual(before, after)


if __name__ == "__main__":
    unittest.main()
