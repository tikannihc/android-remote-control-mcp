import unittest

from devtools.environment import inspect_environment


class EnvironmentInspectionTests(unittest.TestCase):
    def setUp(self):
        self.files = {
            "/jdk17/bin/java",
            "/jdk17/bin/javac",
        }
        self.executables = {
            "python3": "/usr/bin/python3",
            "mvn": "/usr/bin/mvn",
            "jar": "/usr/bin/jar",
        }

    def inspect(self, **overrides):
        options = {
            "environ": {
                "PREFIX": "/data/data/com.termux/files/usr",
                "JAVA_17_HOME": "/jdk17",
            },
            "system": "Linux",
            "machine": "aarch64",
            "which": lambda name: self.executables.get(name),
            "is_executable": lambda path: path in self.files,
        }
        options.update(overrides)
        return inspect_environment(**options)

    def test_valid_termux_arm64_environment_passes(self):
        result = self.inspect()
        self.assertTrue(result["ok"])
        self.assertTrue(all(item["status"] == "PASS"
                            for item in result["checks"]))

    def test_rejects_non_linux_system(self):
        result = self.inspect(system="Windows")
        self.assertFalse(result["ok"])
        self.assertIn("system", {
            item["name"] for item in result["checks"]
            if item["status"] == "FAIL"
        })

    def test_rejects_non_arm64_architecture(self):
        result = self.inspect(machine="x86_64")
        self.assertFalse(result["ok"])

    def test_rejects_invalid_termux_prefix(self):
        result = self.inspect(environ={"PREFIX": "/usr"})
        self.assertFalse(result["ok"])

    def test_detects_missing_python(self):
        self.executables.pop("python3")
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_detects_missing_maven(self):
        self.executables.pop("mvn")
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_detects_missing_jar(self):
        self.executables.pop("jar")
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_detects_missing_jdk_java(self):
        self.files.remove("/jdk17/bin/java")
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_detects_missing_jdk_javac(self):
        self.files.remove("/jdk17/bin/javac")
        result = self.inspect()
        self.assertFalse(result["ok"])

    def test_uses_java_17_home_before_prefix_fallback(self):
        result = self.inspect(
            environ={
                "PREFIX": "/data/data/com.termux/files/usr",
                "JAVA_17_HOME": "/jdk17",
            }
        )
        self.assertTrue(result["ok"])

    def test_java_17_home_takes_precedence_over_prefix_fallback(self):
        fallback = (
            "/data/data/com.termux/files/usr"
            "/lib/jvm/java-17-openjdk"
        )
        self.files = {
            "/jdk17/bin/java",
            "/jdk17/bin/javac",
            fallback + "/bin/java",
            fallback + "/bin/javac",
        }
        result = self.inspect()
        jdk_checks = {
            item["name"]: item
            for item in result["checks"]
            if item["name"].startswith("jdk17_")
        }
        self.assertIn("/jdk17/", jdk_checks["jdk17_java"]["detail"])
        self.assertIn("/jdk17/", jdk_checks["jdk17_javac"]["detail"])

    def test_uses_termux_jdk_fallback_when_java_17_home_unset(self):
        fallback = (
            "/data/data/com.termux/files/usr"
            "/lib/jvm/java-17-openjdk"
        )
        self.files = {
            fallback + "/bin/java",
            fallback + "/bin/javac",
        }
        result = self.inspect(
            environ={"PREFIX": "/data/data/com.termux/files/usr"}
        )
        self.assertTrue(result["ok"])

    def test_inspection_does_not_mutate_environment(self):
        environ = {
            "PREFIX": "/data/data/com.termux/files/usr",
            "JAVA_17_HOME": "/jdk17",
        }
        before = dict(environ)
        self.inspect(environ=environ)
        self.assertEqual(environ, before)


    def test_uses_uname_sysname_instead_of_platform_system(self):
        from types import SimpleNamespace
        from unittest.mock import patch

        with patch(
            "devtools.environment.platform.system",
            return_value="Android",
        ), patch(
            "devtools.environment.os.uname",
            return_value=SimpleNamespace(sysname="Linux"),
        ):
            result = inspect_environment(
                environ={
                    "PREFIX": "/data/data/com.termux/files/usr",
                    "JAVA_17_HOME": "/jdk17",
                },
                machine="aarch64",
                which=lambda name: f"/usr/bin/{name}",
                is_executable=lambda path: True,
            )

        system_check = next(
            check for check in result["checks"]
            if check["name"] == "system"
        )
        self.assertEqual(system_check["status"], "PASS")



if __name__ == "__main__":
    unittest.main()
