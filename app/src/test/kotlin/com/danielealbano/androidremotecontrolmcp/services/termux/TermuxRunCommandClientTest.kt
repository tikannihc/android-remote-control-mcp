package com.danielealbano.androidremotecontrolmcp.services.termux

import android.app.PendingIntent
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TermuxRunCommandClientTest {

    @Test
    fun `callback creation failure removes registered execution`() {
        val dispatcher = TermuxRunCommandResultDispatcher()

        val error = assertThrows(TermuxRunCommandException::class.java) {
            runBlocking {
                awaitRegisteredTermuxResult(
                    dispatcher = dispatcher,
                    executionId = "callback-failure",
                    timeoutMs = 1_000,
                    createCallback = { throw IllegalStateException("callback setup failed") },
                    dispatch = {},
                )
            }
        }

        assertEquals(TermuxRunCommandException.Kind.DISPATCH, error.kind)

        val replacement = dispatcher.register("callback-failure")
        assertTrue(replacement.isActive)
        dispatcher.remove("callback-failure")
    }

    @Test
    fun `dispatch security failure removes registration and cancels callback`() {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val callback = mockk<PendingIntent>(relaxed = true)

        val error = assertThrows(TermuxRunCommandException::class.java) {
            runBlocking {
                awaitRegisteredTermuxResult(
                    dispatcher = dispatcher,
                    executionId = "dispatch-failure",
                    timeoutMs = 1_000,
                    createCallback = { callback },
                    dispatch = { throw SecurityException("permission denied") },
                )
            }
        }

        assertEquals(TermuxRunCommandException.Kind.PERMISSION, error.kind)
        verify(exactly = 1) { callback.cancel() }

        val replacement = dispatcher.register("dispatch-failure")
        assertTrue(replacement.isActive)
        dispatcher.remove("dispatch-failure")
    }

    @Test
    fun `successful callback returns parsed result and cleans up callback`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val callback = mockk<PendingIntent>(relaxed = true)

        val result = awaitRegisteredTermuxResult(
            dispatcher = dispatcher,
            executionId = "success",
            timeoutMs = 1_000,
            createCallback = { callback },
            dispatch = {
                val values = mapOf<String, Any?>(
                    "stdout" to "command output",
                    "stderr" to "diagnostic output",
                    "exitCode" to 0,
                    "err" to -1,
                    "stdout_original_length" to 14L,
                    "stderr_original_length" to 18L,
                )
                val bundle = mockk<android.os.Bundle>()
                every { bundle.containsKey(any()) } answers {
                    values.containsKey(firstArg<String>())
                }
                every { bundle.getString(any()) } answers {
                    values[firstArg<String>()] as? String
                }
                every { bundle.getInt(any()) } answers {
                    (values[firstArg<String>()] as? Number)?.toInt() ?: 0
                }
                every { bundle.get(any()) } answers {
                    values[firstArg<String>()]
                }
                dispatcher.complete("success", bundle)
            },
        )

        assertEquals("command output", result.stdout)
        assertEquals("diagnostic output", result.stderr)
        assertEquals(0, result.exitCode)
        assertEquals(-1, result.internalErrorCode)
        assertEquals(14L, result.stdoutOriginalLength)
        assertEquals(18L, result.stderrOriginalLength)
        verify(exactly = 1) { callback.cancel() }

        val replacement = dispatcher.register("success")
        assertTrue(replacement.isActive)
        dispatcher.remove("success")
    }

    @Test
    fun `timeout maps to timeout error and cleans up callback`() {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val callback = mockk<PendingIntent>(relaxed = true)

        val error = assertThrows(TermuxRunCommandException::class.java) {
            runBlocking {
                awaitRegisteredTermuxResult(
                    dispatcher = dispatcher,
                    executionId = "timeout",
                    timeoutMs = 25,
                    createCallback = { callback },
                    dispatch = {},
                )
            }
        }

        assertEquals(TermuxRunCommandException.Kind.TIMEOUT, error.kind)
        verify(exactly = 1) { callback.cancel() }

        val replacement = dispatcher.register("timeout")
        assertTrue(replacement.isActive)
        dispatcher.remove("timeout")
    }

    @Test
    fun `parent cancellation propagates and cleans up callback`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val callback = mockk<PendingIntent>(relaxed = true)
        val dispatched = CompletableDeferred<Unit>()

        val job = launch {
            awaitRegisteredTermuxResult(
                dispatcher = dispatcher,
                executionId = "parent-cancel",
                timeoutMs = 10_000,
                createCallback = { callback },
                dispatch = { dispatched.complete(Unit) },
            )
        }

        dispatched.await()
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        verify(exactly = 1) { callback.cancel() }

        val replacement = dispatcher.register("parent-cancel")
        assertTrue(replacement.isActive)
        dispatcher.remove("parent-cancel")
    }
}
