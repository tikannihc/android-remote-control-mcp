package com.danielealbano.androidremotecontrolmcp.services.termux

import android.app.PendingIntent
import android.os.Bundle
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TermuxRunCommandResultTest {

    @Suppress("DEPRECATION")
    private fun bundle(values: Map<String, Any?>): Bundle {
        val result = mockk<Bundle>()
        every { result.containsKey(any()) } answers {
            values.containsKey(firstArg<String>())
        }
        every { result.getString(any()) } answers {
            values[firstArg<String>()] as? String
        }
        every { result.getInt(any()) } answers {
            (values[firstArg<String>()] as? Number)?.toInt() ?: 0
        }
        every { result.get(any()) } answers {
            values[firstArg<String>()]
        }
        return result
    }

    @Test
    fun `parses successful command result including separate streams`() {
        val result = TermuxRunCommandResult.fromBundle(
            bundle(
                mapOf(
                    "stdout" to "hello\n",
                    "stderr" to "warning\n",
                    "exitCode" to 0,
                    "err" to -1,
                    "errmsg" to null,
                    "stdout_original_length" to 6L,
                    "stderr_original_length" to 8L,
                ),
            ),
        )

        assertEquals("hello\n", result.stdout)
        assertEquals("warning\n", result.stderr)
        assertEquals(0, result.exitCode)
        assertEquals(-1, result.internalErrorCode)
        assertEquals(6L, result.stdoutOriginalLength)
        assertEquals(8L, result.stderrOriginalLength)
        assertFalse(result.stdoutTruncated)
        assertFalse(result.stderrTruncated)
    }

    @Test
    fun `parses null stderr and accepts numeric length representations`() {
        val result = TermuxRunCommandResult.fromBundle(
            bundle(
                mapOf(
                    "stdout" to "ok",
                    "stderr" to null,
                    "exitCode" to 7,
                    "err" to -1,
                    "stdout_original_length" to "2",
                    "stderr_original_length" to 0,
                ),
            ),
        )

        assertEquals("ok", result.stdout)
        assertEquals(null, result.stderr)
        assertEquals(7, result.exitCode)
        assertEquals(2L, result.stdoutOriginalLength)
        assertEquals(0L, result.stderrOriginalLength)
        assertFalse(result.stdoutTruncated)
        assertFalse(result.stderrTruncated)
    }

    @Test
    fun `detects stdout and stderr truncation from original lengths`() {
        val result = TermuxRunCommandResult.fromBundle(
            bundle(
                mapOf(
                    "stdout" to "abc",
                    "stderr" to "xy",
                    "exitCode" to 0,
                    "err" to -1,
                    "stdout_original_length" to 10L,
                    "stderr_original_length" to 5L,
                ),
            ),
        )

        assertTrue(result.stdoutTruncated)
        assertTrue(result.stderrTruncated)
    }

    @Test
    fun `missing result fields remain distinguishable from exit zero`() {
        val result = TermuxRunCommandResult.fromBundle(bundle(emptyMap()))

        assertEquals("", result.stdout)
        assertEquals(null, result.stderr)
        assertEquals(null, result.exitCode)
        assertEquals(null, result.internalErrorCode)
        assertFalse(result.stdoutTruncated)
        assertFalse(result.stderrTruncated)
    }

    @Test
    fun `missing callback bundle creates an explicit result error`() {
        val result = TermuxRunCommandResult.missingBundle()

        assertEquals(null, result.exitCode)
        assertEquals(null, result.internalErrorCode)
        assertTrue(result.internalErrorMessage!!.contains("did not contain"))
    }

    @Test
    fun `dispatcher completes only the matching execution ID`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val first = dispatcher.register("task-1")
        val second = dispatcher.register("task-2")

        dispatcher.complete(
            "task-2",
            bundle(mapOf("stdout" to "second", "exitCode" to 0, "err" to -1)),
        )

        assertFalse(first.isCompleted)
        assertTrue(second.isCompleted)
        assertEquals("second", second.await().stdout)
    }

    @Test
    fun `dispatcher reports missing bundle for matching execution ID`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val result = dispatcher.register("task-missing")

        dispatcher.completeMissing("task-missing")

        assertTrue(result.isCompleted)
        assertEquals(null, result.await().exitCode)
        assertTrue(result.await().internalErrorMessage!!.contains("did not contain"))
    }

    @Test
    fun `dispatcher rejects duplicate pending execution IDs`() {
        val dispatcher = TermuxRunCommandResultDispatcher()
        dispatcher.register("duplicate")

        assertThrows(IllegalStateException::class.java) {
            dispatcher.register("duplicate")
        }
    }

    @Test
    fun `dispatcher removal prevents late callback completion`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val result = dispatcher.register("cancelled")
        dispatcher.remove("cancelled")
        dispatcher.completeMissing("cancelled")

        assertFalse(result.isCompleted)
    }

    @Test
    fun `callback construction failure removes registered execution`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()

        val error = assertThrows(TermuxRunCommandException::class.java) {
            runBlocking {
                awaitRegisteredTermuxResult(
                    dispatcher = dispatcher,
                    executionId = "callback-setup-failure",
                    timeoutMs = 1_000,
                    createCallback = { throw IllegalStateException("callback setup failed") },
                    dispatch = {},
                )
            }
        }
        assertEquals(TermuxRunCommandException.Kind.DISPATCH, error.kind)

        val replacement = dispatcher.register("callback-setup-failure")
        assertFalse(replacement.isCompleted)
        dispatcher.remove("callback-setup-failure")
    }

    @Test
    fun `dispatch failure removes registration and cancels callback`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val callback = mockk<PendingIntent>(relaxed = true)

        val error = assertThrows(TermuxRunCommandException::class.java) {
            runBlocking {
                awaitRegisteredTermuxResult(
                    dispatcher = dispatcher,
                    executionId = "dispatch-failure",
                    timeoutMs = 1_000,
                    createCallback = { callback },
                    dispatch = { throw IllegalStateException("dispatch failed") },
                )
            }
        }
        assertEquals(TermuxRunCommandException.Kind.DISPATCH, error.kind)

        io.mockk.verify { callback.cancel() }
        val replacement = dispatcher.register("dispatch-failure")
        assertFalse(replacement.isCompleted)
        dispatcher.remove("dispatch-failure")
    }

    @Test
    fun `callback timeout removes registration and cancels callback`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val callback = mockk<PendingIntent>(relaxed = true)

        val error = assertThrows(TermuxRunCommandException::class.java) {
            runBlocking {
                awaitRegisteredTermuxResult(
                    dispatcher = dispatcher,
                    executionId = "callback-timeout",
                    timeoutMs = 1,
                    createCallback = { callback },
                    dispatch = {},
                )
            }
        }

        assertEquals(TermuxRunCommandException.Kind.TIMEOUT, error.kind)
        io.mockk.verify { callback.cancel() }
        val replacement = dispatcher.register("callback-timeout")
        assertFalse(replacement.isCompleted)
        dispatcher.remove("callback-timeout")
    }

    @Test
    fun `coroutine cancellation removes registration and cancels callback`() = runBlocking {
        val dispatcher = TermuxRunCommandResultDispatcher()
        val callback = mockk<PendingIntent>(relaxed = true)
        val dispatchStarted = CompletableDeferred<Unit>()

        val job = launch {
            awaitRegisteredTermuxResult(
                dispatcher = dispatcher,
                executionId = "coroutine-cancelled",
                timeoutMs = 60_000,
                createCallback = { callback },
                dispatch = { dispatchStarted.complete(Unit) },
            )
        }

        dispatchStarted.await()
        job.cancelAndJoin()

        io.mockk.verify { callback.cancel() }
        val replacement = dispatcher.register("coroutine-cancelled")
        assertFalse(replacement.isCompleted)
        dispatcher.remove("coroutine-cancelled")
    }

}
