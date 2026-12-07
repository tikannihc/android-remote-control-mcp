package com.danielealbano.androidremotecontrolmcp.services.termux.approval

import com.danielealbano.androidremotecontrolmcp.services.termux.PreparedTermuxCommand
import com.danielealbano.androidremotecontrolmcp.services.termux.TermuxCommandId
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TermuxApprovalCoordinatorImplTest {
    private val notifier = mockk<TermuxApprovalNotifier>(relaxed = true)
    private val coordinator = TermuxApprovalCoordinatorImpl(notifier)

    @BeforeEach
    fun setUp() {
        every { notifier.canNotify() } returns true
        coordinator.open()
    }

    @Test
    fun approvalReturnsExactPreparedCommandSnapshot() =
        runTest {
            val mutableArguments = mutableListOf("--safe")
            val command = preparedCommand(mutableArguments)
            val result = async { coordinator.request(command, TIMEOUT_MS) }
            runCurrent()

            mutableArguments += "--changed-after-request"
            coordinator.resolve(1, true)

            val approved = result.await()
            assertEquals(TermuxApprovalVerdict.APPROVED, approved.verdict)
            assertEquals(listOf("--safe"), approved.approvedCommand?.arguments)
            assertEquals(command.commandPath, approved.approvedCommand?.commandPath)
            assertEquals(false, approved.approvedCommand?.background)
            assertTrue(coordinator.pending.value.isEmpty())
            verifyOrder {
                notifier.post(PendingTermuxApproval(1, "git_status", "Git status: projects/repo"))
                notifier.cancel(1)
            }
        }

    @Test
    fun denialNeverReturnsAnApprovedCommand() =
        runTest {
            val result = async { coordinator.request(preparedCommand(), TIMEOUT_MS) }
            runCurrent()
            coordinator.resolve(1, false)
            val denied = result.await()
            assertEquals(TermuxApprovalVerdict.DENIED, denied.verdict)
            assertNull(denied.approvedCommand)
        }

    @Test
    fun timeoutNeverReturnsAnApprovedCommand() =
        runTest {
            val result = async { coordinator.request(preparedCommand(), TIMEOUT_MS) }
            runCurrent()
            advanceTimeBy(TIMEOUT_MS + 1)
            val timedOut = result.await()
            assertEquals(TermuxApprovalVerdict.TIMED_OUT, timedOut.verdict)
            assertNull(timedOut.approvedCommand)
            verify(exactly = 1) { notifier.cancel(1) }
        }

    @Test
    fun unavailableNotificationChannelFailsClosed() =
        runTest {
            every { notifier.canNotify() } returns false
            val result = coordinator.request(preparedCommand(), TIMEOUT_MS)
            assertEquals(TermuxApprovalVerdict.UNAVAILABLE, result.verdict)
            assertNull(result.approvedCommand)
            verify(exactly = 0) { notifier.post(any()) }
        }

    @Test
    fun backgroundCommandIsRejectedByApprovalGate() =
        runTest {
            val result = coordinator.request(preparedCommand().copy(background = true), TIMEOUT_MS)
            assertEquals(TermuxApprovalVerdict.UNAVAILABLE, result.verdict)
            assertNull(result.approvedCommand)
            verify(exactly = 0) { notifier.post(any()) }
        }

    @Test
    fun concurrentRequestsReceiveDistinctIdentifiers() =
        runTest {
            val first = async { coordinator.request(preparedCommand(), TIMEOUT_MS) }
            val second = async {
                coordinator.request(
                    preparedCommand().copy(approvalSummary = "Read file: README.md"),
                    TIMEOUT_MS,
                )
            }
            runCurrent()
            assertEquals(listOf(1, 2), coordinator.pending.value.map { it.id })
            coordinator.resolve(1, true)
            coordinator.resolve(2, false)
            assertEquals(TermuxApprovalVerdict.APPROVED, first.await().verdict)
            assertEquals(TermuxApprovalVerdict.DENIED, second.await().verdict)
        }

    @Test
    fun unknownApprovalIdentifierCannotApproveARequest() =
        runTest {
            val result = async { coordinator.request(preparedCommand(), TIMEOUT_MS) }
            runCurrent()
            coordinator.resolve(999, true)
            coordinator.resolve(1, false)
            assertEquals(TermuxApprovalVerdict.DENIED, result.await().verdict)
            verify(exactly = 1) { notifier.cancel(999) }
        }

    @Test
    fun closingCoordinatorCancelsAllPendingRequests() =
        runTest {
            val first = async { coordinator.request(preparedCommand(), TIMEOUT_MS) }
            val second = async { coordinator.request(preparedCommand(), TIMEOUT_MS) }
            runCurrent()
            coordinator.close()
            runCurrent()
            assertEquals(TermuxApprovalVerdict.CANCELLED, first.await().verdict)
            assertEquals(TermuxApprovalVerdict.CANCELLED, second.await().verdict)
            assertTrue(coordinator.pending.value.isEmpty())
        }

    @Test
    fun requestWhileClosedIsCancelledWithoutNotification() =
        runTest {
            coordinator.close()
            val result = coordinator.request(preparedCommand(), TIMEOUT_MS)
            assertEquals(TermuxApprovalVerdict.CANCELLED, result.verdict)
            verify(exactly = 0) { notifier.post(any()) }
        }

    @Test
    fun notificationFailureFailsClosedAndRemovesPendingRequest() =
        runTest {
            every { notifier.post(any()) } throws IllegalStateException("notification unavailable")
            val result = coordinator.request(preparedCommand(), TIMEOUT_MS)
            assertEquals(TermuxApprovalVerdict.UNAVAILABLE, result.verdict)
            assertNull(result.approvedCommand)
            assertTrue(coordinator.pending.value.isEmpty())
            verify(exactly = 1) { notifier.cancel(1) }
        }

    @Test
    fun callerCancellationRemovesPendingRequest() =
        runTest {
            val result = async { coordinator.request(preparedCommand(), TIMEOUT_MS) }
            runCurrent()
            result.cancel()
            runCurrent()
            assertTrue(coordinator.pending.value.isEmpty())
            verify(exactly = 1) { notifier.cancel(1) }
        }

    private fun preparedCommand(arguments: List<String> = listOf("--no-optional-locks")) =
        PreparedTermuxCommand(
            commandId = TermuxCommandId.GIT_STATUS,
            commandPath = "/data/data/com.termux/files/usr/bin/git",
            arguments = arguments,
            workdir = "/data/data/com.termux/files/home",
            timeoutMs = 30_000L,
            approvalSummary = "Git status: projects/repo",
            background = false,
        )

    private companion object {
        const val TIMEOUT_MS = 60_000L
    }
}
