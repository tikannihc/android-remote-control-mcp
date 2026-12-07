package com.danielealbano.androidremotecontrolmcp.services.termux

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

class TermuxCommandPolicyTest {
    @TempDir
    lateinit var home: File

    private val policy = TermuxCommandPolicy()

    @Test
    fun listDirectoryUsesFixedExecutableAndHomeScopedPath() {
        val result = policy.prepare(
            commandId = "list_directory",
            arguments = mapOf("path" to "projects/arcmcp-fix"),
            homeDirectory = home.path,
        )

        assertEquals(TermuxCommandPolicy.LS_PATH, result.commandPath)
        assertEquals(
            listOf("-la", "--", File(home, "projects/arcmcp-fix").canonicalPath),
            result.arguments,
        )
        assertEquals(home.canonicalPath, result.workdir)
        assertFalse(result.background)
        assertTrue(result.approvalSummary.contains("projects/arcmcp-fix"))
    }

    @Test
    fun readFileIsBoundedAndUsesFixedExecutable() {
        val result = policy.prepare(
            commandId = "read_file",
            arguments = mapOf("path" to "README.md"),
            homeDirectory = home.path,
        )

        assertEquals(TermuxCommandPolicy.HEAD_PATH, result.commandPath)
        assertEquals(
            listOf("-c", TermuxCommandPolicy.MAX_READ_BYTES.toString(), "--", File(home, "README.md").canonicalPath),
            result.arguments,
        )
        assertEquals(TermuxCommandPolicy.DEFAULT_TIMEOUT_MS, result.timeoutMs)
    }

    @Test
    fun gitStatusUsesFixedArgumentsAndDisablesOptionalLocks() {
        val result = policy.prepare(
            commandId = "git_status",
            arguments = mapOf("repo" to "projects/arcmcp-fix"),
            homeDirectory = home.path,
        )

        assertEquals(TermuxCommandPolicy.GIT_PATH, result.commandPath)
        assertEquals(
            listOf(
                "-c",
                "core.fsmonitor=false",
                "--no-optional-locks",
                "-C",
                File(home, "projects/arcmcp-fix").canonicalPath,
                "status",
                "--short",
                "--branch",
                "--untracked-files=normal",
            ),
            result.arguments,
        )
        assertEquals(TermuxCommandPolicy.GIT_TIMEOUT_MS, result.timeoutMs)
    }

    @Test
    fun gitDiffScopesOptionalFilePathToRepository() {
        val result = policy.prepare(
            commandId = "git_diff",
            arguments = mapOf("repo" to "projects/arcmcp-fix", "path" to "app/src/main/AndroidManifest.xml"),
            homeDirectory = home.path,
        )

        assertEquals(TermuxCommandPolicy.GIT_PATH, result.commandPath)
        assertEquals(
            listOf(
                "--no-optional-locks",
                "--literal-pathspecs",
                "-C",
                File(home, "projects/arcmcp-fix").canonicalPath,
                "diff",
                "--no-ext-diff",
                "--no-textconv",
                "--no-color",
                "--",
                "app/src/main/AndroidManifest.xml",
            ),
            result.arguments,
        )
    }

    @Test
    fun unknownCommandIdIsRejected() {
        assertThrows(TermuxCommandPolicyException::class.java) {
            policy.prepare("run_arbitrary", emptyMap(), home.path)
        }
    }

    @Test
    fun unknownArgumentsAreRejected() {
        assertThrows(TermuxCommandPolicyException::class.java) {
            policy.prepare("git_status", mapOf("repo" to "project", "command_path" to "/bin/sh"), home.path)
        }
    }

    @Test
    fun absolutePathsAreRejected() {
        assertThrows(TermuxCommandPolicyException::class.java) {
            policy.prepare("read_file", mapOf("path" to "/etc/passwd"), home.path)
        }
    }

    @Test
    fun parentTraversalIsRejected() {
        assertThrows(TermuxCommandPolicyException::class.java) {
            policy.prepare("read_file", mapOf("path" to "../outside.txt"), home.path)
        }
    }

    @Test
    fun gitDiffPathTraversalIsRejected() {
        assertThrows(TermuxCommandPolicyException::class.java) {
            policy.prepare(
                "git_diff",
                mapOf("repo" to "projects/repo", "path" to "../../outside.txt"),
                home.path,
            )
        }
    }

    @Test
    fun controlCharactersAreRejected() {
        assertThrows(TermuxCommandPolicyException::class.java) {
            policy.prepare("read_file", mapOf("path" to "bad\nname"), home.path)
        }
    }

    @Test
    fun overlongRelativePathsAreRejected() {
        assertThrows(TermuxCommandPolicyException::class.java) {
            policy.prepare(
                "read_file",
                mapOf("path" to "a".repeat(TermuxCommandPolicy.MAX_RELATIVE_PATH_CHARS + 1)),
                home.path,
            )
        }
    }

    @Test
    fun relativeHomeDirectoryIsRejected() {
        assertThrows(TermuxCommandPolicyException::class.java) {
            policy.prepare("list_directory", emptyMap(), "relative/home")
        }
    }

    @Test
    fun symlinkEscapingHomeIsRejected() {
        val outside = File(home.parentFile, "termux-policy-outside-" + System.nanoTime()).apply {
            writeText("outside")
        }
        val link = File(home, "outside-link")
        try {
            try {
                Files.createSymbolicLink(link.toPath(), outside.toPath())
            } catch (_: Exception) {
                assumeTrue(false, "Symbolic links are unavailable in this test environment")
            }
            assertThrows(TermuxCommandPolicyException::class.java) {
                policy.prepare("read_file", mapOf("path" to "outside-link"), home.path)
            }
        } finally {
            link.delete()
            outside.delete()
        }
    }

    @Test
    fun gitDiffUsesLiteralPathspecMode() {
        val result = policy.prepare(
            commandId = "git_diff",
            arguments = mapOf("repo" to "projects/arcmcp-fix", "path" to ":(top)README.md"),
            homeDirectory = home.path,
        )
        assertTrue(result.arguments.contains("--literal-pathspecs"))
    }
}
