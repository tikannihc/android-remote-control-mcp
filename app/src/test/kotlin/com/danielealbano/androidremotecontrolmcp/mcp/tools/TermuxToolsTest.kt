package com.danielealbano.androidremotecontrolmcp.mcp.tools

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.mcp.TermuxToolDeps
import com.danielealbano.androidremotecontrolmcp.services.termux.TermuxCommandPolicy
import com.danielealbano.androidremotecontrolmcp.services.termux.TermuxRunCommandClient
import com.danielealbano.androidremotecontrolmcp.services.termux.TermuxRunCommandException
import com.danielealbano.androidremotecontrolmcp.services.termux.TermuxRunCommandResult
import com.danielealbano.androidremotecontrolmcp.services.termux.PreparedTermuxCommand
import com.danielealbano.androidremotecontrolmcp.services.termux.approval.TermuxApprovalCoordinator
import com.danielealbano.androidremotecontrolmcp.services.termux.approval.TermuxApprovalResult
import com.danielealbano.androidremotecontrolmcp.services.termux.approval.TermuxApprovalVerdict
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class TermuxToolsTest {
    private val policy = TermuxCommandPolicy()
    private val approval = mockk<TermuxApprovalCoordinator>(relaxed = true)
    private val client = mockk<TermuxRunCommandClient>()

    private val handler = TermuxRunCommandHandler(
        TermuxToolDeps(policy, approval, client),
    )

    private fun params(commandId: String = "list_directory") = buildJsonObject {
        put("command_id", commandId)
        put("path", "projects")
    }

    private fun result(
        stdout: String = "ok",
        exitCode: Int? = 0,
    ) = TermuxRunCommandResult(
        stdout = stdout,
        stderr = null,
        exitCode = exitCode,
        internalErrorCode = null,
        internalErrorMessage = null,
        stdoutOriginalLength = null,
        stderrOriginalLength = null,
    )

    private fun CallToolResult.text(): String =
        (content.single() as TextContent).text

    @Test
    fun `denied approval never dispatches command`() = runTest {
        coEvery { approval.request(any(), any()) } returns
            TermuxApprovalResult(TermuxApprovalVerdict.DENIED)

        val error = runCatching { handler.execute(params()) }.exceptionOrNull()

        assertTrue(error is McpToolException.PermissionDenied, error.toString())
        coVerify(exactly = 0) { client.execute(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `approved snapshot is the exact command dispatched`() = runTest {
        val approved = PreparedTermuxCommand(
            commandId = com.danielealbano.androidremotecontrolmcp.services.termux.TermuxCommandId.LIST_DIRECTORY,
            commandPath = "/approved/ls",
            arguments = listOf("--approved-snapshot"),
            workdir = "/approved/workdir",
            timeoutMs = 12_345L,
            approvalSummary = "Approved snapshot",
            background = false,
        )
        coEvery { approval.request(any(), any()) } returns
            TermuxApprovalResult(TermuxApprovalVerdict.APPROVED, approved)
        coEvery {
            client.execute(
                commandPath = any(),
                arguments = any(),
                workdir = any(),
                background = any(),
            )
        } returns result("snapshot-output")

        val response = handler.execute(params())
        val text = response.text()

        assertTrue(text.contains("snapshot-output"))
        assertTrue(text.contains("command_id: list_directory"))
        coVerify(exactly = 1) {
            client.execute(
                commandPath = "/approved/ls",
                arguments = listOf("--approved-snapshot"),
                workdir = "/approved/workdir",
                background = false,
            )
        }
    }

    @Test
    fun `invalid command parameters are rejected before approval`() = runTest {
        val invalid = buildJsonObject {
            put("command_id", "unknown_command")
        }

        val error = runCatching { handler.execute(invalid) }.exceptionOrNull()

        assertTrue(error is McpToolException.InvalidParams, error.toString())
        coVerify(exactly = 0) { approval.request(any(), any()) }
        coVerify(exactly = 0) { client.execute(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `approval timeout maps to MCP timeout without dispatch`() = runTest {
        coEvery { approval.request(any(), any()) } returns
            TermuxApprovalResult(TermuxApprovalVerdict.TIMED_OUT)

        val error = runCatching { handler.execute(params()) }.exceptionOrNull()

        assertTrue(error is McpToolException.Timeout, error.toString())
        coVerify(exactly = 0) { client.execute(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `client timeout maps to MCP timeout and warns remote process may continue`() = runTest {
        val prepared = policy.prepare("list_directory", mapOf("path" to "projects"))
        coEvery { approval.request(any(), any()) } returns
            TermuxApprovalResult(TermuxApprovalVerdict.APPROVED, prepared)
        coEvery {
            client.execute(
                commandPath = any(),
                arguments = any(),
                workdir = any(),
                background = any(),
            )
        } throws TermuxRunCommandException(
            TermuxRunCommandException.Kind.TIMEOUT,
            "Callback timed out.",
        )

        val error = runCatching { handler.execute(params()) }.exceptionOrNull()

        assertTrue(error is McpToolException.Timeout, error.toString())
        assertTrue(error?.message.orEmpty().contains("remote command may still be running"))
    }

    @Test
    fun `client permission failure maps to MCP permission denied`() = runTest {
        val prepared = policy.prepare("list_directory", mapOf("path" to "projects"))
        coEvery { approval.request(any(), any()) } returns
            TermuxApprovalResult(TermuxApprovalVerdict.APPROVED, prepared)
        coEvery {
            client.execute(
                commandPath = any(),
                arguments = any(),
                workdir = any(),
                background = any(),
            )
        } throws TermuxRunCommandException(
            TermuxRunCommandException.Kind.PERMISSION,
            "Permission missing.",
        )

        val error = runCatching { handler.execute(params()) }.exceptionOrNull()

        assertTrue(error is McpToolException.PermissionDenied, error.toString())
    }
}
