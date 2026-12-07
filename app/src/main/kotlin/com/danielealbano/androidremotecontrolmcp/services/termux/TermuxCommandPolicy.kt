package com.danielealbano.androidremotecontrolmcp.services.termux

import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class TermuxCommandId(val value: String) {
    LIST_DIRECTORY("list_directory"),
    READ_FILE("read_file"),
    GIT_STATUS("git_status"),
    GIT_DIFF("git_diff");

    companion object {
        fun fromValue(value: String): TermuxCommandId? = entries.firstOrNull { it.value == value }
    }
}

data class PreparedTermuxCommand(
    val commandId: TermuxCommandId,
    val commandPath: String,
    val arguments: List<String>,
    val workdir: String,
    val timeoutMs: Long,
    val approvalSummary: String,
    val background: Boolean = false,
)

class TermuxCommandPolicyException(message: String) : IllegalArgumentException(message)

/**
 * Converts a stable command ID and typed string arguments into a fixed Termux RUN_COMMAND invocation.
 *
 * The caller never supplies an executable path, shell string, workdir, timeout, or background flag.
 * All paths are constrained to the Termux home directory, and commands are passed as an argument
 * vector to RUN_COMMAND rather than through a shell.
 */
@Singleton
class TermuxCommandPolicy @Inject constructor() {
    fun prepare(
        commandId: String,
        arguments: Map<String, String>,
        homeDirectory: String = TERMUX_HOME,
    ): PreparedTermuxCommand {
        val id = TermuxCommandId.fromValue(commandId)
            ?: throw TermuxCommandPolicyException("Unsupported Termux command ID.")

        val requestedHome = File(homeDirectory)
        if (!requestedHome.isAbsolute) {
            throw TermuxCommandPolicyException("Termux home directory must be absolute.")
        }
        val home = try {
            requestedHome.canonicalFile
        } catch (_: Exception) {
            throw TermuxCommandPolicyException("Termux home directory is invalid.")
        }

        return when (id) {
            TermuxCommandId.LIST_DIRECTORY -> {
                requireOnlyKeys(arguments, setOf("path"))
                val relative = arguments["path"] ?: "."
                val target = resolveUnderHome(home, relative, "path")
                PreparedTermuxCommand(
                    commandId = id,
                    commandPath = LS_PATH,
                    arguments = listOf("-la", "--", target.path),
                    workdir = home.path,
                    timeoutMs = DEFAULT_TIMEOUT_MS,
                    approvalSummary = "List directory: " + displayRelative(relative),
                )
            }

            TermuxCommandId.READ_FILE -> {
                requireOnlyKeys(arguments, setOf("path"))
                val relative = requiredArgument(arguments, "path")
                val target = resolveUnderHome(home, relative, "path")
                PreparedTermuxCommand(
                    commandId = id,
                    commandPath = HEAD_PATH,
                    arguments = listOf("-c", MAX_READ_BYTES.toString(), "--", target.path),
                    workdir = home.path,
                    timeoutMs = DEFAULT_TIMEOUT_MS,
                    approvalSummary = "Read file (first " + MAX_READ_BYTES + " bytes): " + displayRelative(relative),
                )
            }

            TermuxCommandId.GIT_STATUS -> {
                requireOnlyKeys(arguments, setOf("repo"))
                val relativeRepo = requiredArgument(arguments, "repo")
                val repo = resolveUnderHome(home, relativeRepo, "repo")
                PreparedTermuxCommand(
                    commandId = id,
                    commandPath = GIT_PATH,
                    arguments = listOf(
                        "-c",
                        "core.fsmonitor=false",
                        "--no-optional-locks",
                        "-C",
                        repo.path,
                        "status",
                        "--short",
                        "--branch",
                        "--untracked-files=normal",
                    ),
                    workdir = home.path,
                    timeoutMs = GIT_TIMEOUT_MS,
                    approvalSummary = "Git status: " + displayRelative(relativeRepo),
                )
            }

            TermuxCommandId.GIT_DIFF -> {
                requireOnlyKeys(arguments, setOf("repo", "path"))
                val relativeRepo = requiredArgument(arguments, "repo")
                val repo = resolveUnderHome(home, relativeRepo, "repo")
                val relativeFile = arguments["path"]?.let {
                    validateRelativePath(it, "path")
                    resolveUnderRoot(repo, it, "path").relativeTo(repo.canonicalFile).path
                }
                val commandArguments = buildList {
                    add("--no-optional-locks")
                    add("--literal-pathspecs")
                    add("-C")
                    add(repo.path)
                    add("diff")
                    add("--no-ext-diff")
                    add("--no-textconv")
                    add("--no-color")
                    add("--")
                    relativeFile?.let(::add)
                }
                PreparedTermuxCommand(
                    commandId = id,
                    commandPath = GIT_PATH,
                    arguments = commandArguments,
                    workdir = home.path,
                    timeoutMs = GIT_TIMEOUT_MS,
                    approvalSummary = buildString {
                        append("Git diff: ")
                        append(displayRelative(relativeRepo))
                        relativeFile?.let {
                            append(" / ")
                            append(it)
                        }
                    },
                )
            }
        }
    }

    private fun requireOnlyKeys(
        arguments: Map<String, String>,
        allowed: Set<String>,
    ) {
        val unknown = arguments.keys - allowed
        if (unknown.isNotEmpty()) {
            throw TermuxCommandPolicyException("Unsupported argument: " + unknown.sorted().first() + ".")
        }
    }

    private fun requiredArgument(
        arguments: Map<String, String>,
        name: String,
    ): String = arguments[name]?.takeIf(String::isNotBlank)
        ?: throw TermuxCommandPolicyException("Missing required argument: " + name + ".")

    private fun validateRelativePath(
        value: String,
        name: String,
    ): String {
        if (value.isBlank()) {
            throw TermuxCommandPolicyException(name + " must not be blank.")
        }
        if (value.length > MAX_RELATIVE_PATH_CHARS) {
            throw TermuxCommandPolicyException(name + " exceeds the maximum path length.")
        }
        if (value.startsWith("/") || value.startsWith("~")) {
            throw TermuxCommandPolicyException(name + " must be relative to the Termux home directory.")
        }
        if ('\\' in value || value.any(Char::isISOControl)) {
            throw TermuxCommandPolicyException(name + " contains an unsupported character.")
        }
        if (value.split('/').any { it == ".." }) {
            throw TermuxCommandPolicyException(name + " must not contain parent-directory traversal.")
        }
        return value
    }

    private fun resolveUnderHome(
        home: File,
        relativePath: String,
        name: String,
    ): File {
        validateRelativePath(relativePath, name)
        return resolveUnderRoot(home, relativePath, name)
    }

    private fun resolveUnderRoot(
        root: File,
        relativePath: String,
        name: String,
    ): File {
        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, relativePath).canonicalFile
        val rootPath = canonicalRoot.path
        if (target.path != rootPath && !target.path.startsWith(rootPath + File.separator)) {
            throw TermuxCommandPolicyException(name + " resolves outside its allowed directory.")
        }
        return target
    }

    private fun displayRelative(value: String): String = value.take(MAX_DISPLAY_PATH_CHARS)

    companion object {
        const val TERMUX_HOME = "/data/data/com.termux/files/home"
        const val TERMUX_BIN = "/data/data/com.termux/files/usr/bin"
        const val LS_PATH = TERMUX_BIN + "/ls"
        const val HEAD_PATH = TERMUX_BIN + "/head"
        const val GIT_PATH = TERMUX_BIN + "/git"
        const val MAX_READ_BYTES = 65_536
        const val MAX_RELATIVE_PATH_CHARS = 1_024
        const val DEFAULT_TIMEOUT_MS = 30_000L
        const val GIT_TIMEOUT_MS = 60_000L
        private const val MAX_DISPLAY_PATH_CHARS = 240
    }
}
