package com.danielealbano.androidremotecontrolmcp.mcp.tools

import com.danielealbano.androidremotecontrolmcp.data.model.ToolPermissionsConfig
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.mcp.TermuxToolDeps
import com.danielealbano.androidremotecontrolmcp.services.termux.TermuxCommandId
import com.danielealbano.androidremotecontrolmcp.services.termux.TermuxCommandPolicyException
import com.danielealbano.androidremotecontrolmcp.services.termux.TermuxRunCommandException
import com.danielealbano.androidremotecontrolmcp.services.termux.approval.TermuxApprovalVerdict
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private const val TOOL_NAME = "termux_run_command"
private const val APPROVAL_TIMEOUT_MS = 120_000L

private val ALLOWED_ARGUMENT_KEYS = setOf("command_id", "path", "repo")

class TermuxRunCommandHandler(
    private val deps: TermuxToolDeps,
) {
    suspend fun execute(params: JsonObject?): CallToolResult {
        val commandId = McpToolUtils.requireString(params, "command_id")

        val unknownKeys = params.orEmpty().keys - ALLOWED_ARGUMENT_KEYS
        if (unknownKeys.isNotEmpty()) {
            throw McpToolException.InvalidParams(
                "Unsupported argument(s): ${unknownKeys.sorted().joinToString(", ")}",
            )
        }

        val commandArguments = buildMap {
            for (key in listOf("path", "repo")) {
                if (params?.containsKey(key) == true) {
                    put(key, McpToolUtils.optionalString(params, key, ""))
                }
            }
        }

        val prepared = try {
            deps.commandPolicy.prepare(commandId, commandArguments)
        } catch (e: TermuxCommandPolicyException) {
            throw McpToolException.InvalidParams(
                e.message ?: "Invalid Termux command parameters.",
                e,
            )
        }

        val approval = try {
            deps.approvalCoordinator.request(prepared, APPROVAL_TIMEOUT_MS)
        } catch (e: CancellationException) {
            throw e
        }

        val approvedCommand = when (approval.verdict) {
            TermuxApprovalVerdict.APPROVED ->
                approval.approvedCommand
                    ?: throw McpToolException.InternalError(
                        "Approval was granted without an approved command snapshot.",
                    )
            TermuxApprovalVerdict.DENIED ->
                throw McpToolException.PermissionDenied("Termux command approval was denied.")
            TermuxApprovalVerdict.TIMED_OUT ->
                throw McpToolException.Timeout("Termux command approval timed out.")
            TermuxApprovalVerdict.CANCELLED ->
                throw McpToolException.ActionFailed(
                    "Termux command approval was cancelled because the server stopped.",
                )
            TermuxApprovalVerdict.UNAVAILABLE ->
                throw McpToolException.PermissionDenied(
                    "Termux command approval is unavailable. Command execution was blocked.",
                )
        }

        val result = try {
            // The client callback timeout is independent of the policy timeout.
            // A callback timeout does not guarantee that the remote Termux process was stopped.
            deps.runCommandClient.execute(
                commandPath = approvedCommand.commandPath,
                arguments = approvedCommand.arguments,
                workdir = approvedCommand.workdir,
                background = false,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: TermuxRunCommandException) {
            when (e.kind) {
                TermuxRunCommandException.Kind.PERMISSION ->
                    throw McpToolException.PermissionDenied(
                        e.message ?: "Termux RUN_COMMAND permission is unavailable.",
                        e,
                    )
                TermuxRunCommandException.Kind.TIMEOUT ->
                    throw McpToolException.Timeout(
                        (e.message ?: "Termux callback timed out.") +
                            " The remote command may still be running.",
                        e,
                    )
                TermuxRunCommandException.Kind.DISPATCH,
                TermuxRunCommandException.Kind.TERMUX,
                TermuxRunCommandException.Kind.RESULT ->
                    throw McpToolException.ActionFailed(
                        e.message ?: "Termux command execution failed.",
                        e,
                    )
            }
        }

        val output = buildString {
            appendLine("command_id: ${approvedCommand.commandId.value}")
            appendLine("exit_code: ${result.exitCode ?: "unknown"}")
            appendLine("stdout_truncated: ${result.stdoutTruncated}")
            appendLine("stderr_truncated: ${result.stderrTruncated}")
            appendLine("stdout:")
            appendLine(result.stdout)
            result.stderr?.let {
                appendLine("stderr:")
                appendLine(it)
            }
            result.internalErrorCode?.let { appendLine("internal_error_code: $it") }
            result.internalErrorMessage?.let { appendLine("internal_error: $it") }
        }

        return McpToolUtils.untrustedTextResult(output)
    }

    fun register(
        registrar: LoggedToolRegistrar,
        toolNamePrefix: String,
    ) {
        registrar.addTool(
            toolName = TOOL_NAME,
            name = "$toolNamePrefix$TOOL_NAME",
            description =
                "Runs one of the fixed, policy-controlled Termux commands. " +
                    "Every invocation requires user approval. Paths are restricted to Termux home. " +
                    "No arbitrary executable, shell string, working directory, or background mode is accepted.",
            inputSchema =
                ToolSchema(
                    properties =
                        buildJsonObject {
                            putJsonObject("command_id") {
                                put("type", "string")
                                put(
                                    "enum",
                                    buildJsonArray {
                                        TermuxCommandId.entries.forEach { add(JsonPrimitive(it.value)) }
                                    },
                                )
                                put("description", "Fixed command ID: list_directory, read_file, git_status, git_diff.")
                            }
                            putJsonObject("path") {
                                put("type", "string")
                                put("description", "Path relative to Termux home. Required by read_file; optional for list_directory and git_diff.")
                            }
                            putJsonObject("repo") {
                                put("type", "string")
                                put("description", "Repository path relative to Termux home. Required by git_status and git_diff.")
                            }
                        },
                    required = listOf("command_id"),
                ),
        ) { request -> execute(request.arguments) }
    }
}

fun registerTermuxTools(
    registrar: LoggedToolRegistrar,
    deps: TermuxToolDeps,
    toolNamePrefix: String,
    perms: ToolPermissionsConfig,
) {
    if (perms.isToolEnabled(TOOL_NAME)) {
        TermuxRunCommandHandler(deps).register(registrar, toolNamePrefix)
    }
}
