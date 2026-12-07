package com.danielealbano.androidremotecontrolmcp.services.termux.approval

import com.danielealbano.androidremotecontrolmcp.services.termux.PreparedTermuxCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

private const val MAX_DISPLAY_SUMMARY_CHARS = 500
private const val ELLIPSIS = "…"

data class PendingTermuxApproval(
    val id: Int,
    val commandId: String,
    val summary: String,
) {
    val displaySummary: String
        get() =
            if (summary.length > MAX_DISPLAY_SUMMARY_CHARS) {
                summary.take(MAX_DISPLAY_SUMMARY_CHARS) + ELLIPSIS
            } else {
                summary
            }
}

enum class TermuxApprovalVerdict {
    APPROVED,
    DENIED,
    TIMED_OUT,
    CANCELLED,
    UNAVAILABLE,
}

data class TermuxApprovalResult(
    val verdict: TermuxApprovalVerdict,
    val approvedCommand: PreparedTermuxCommand? = null,
)

interface TermuxApprovalNotifier {
    fun canNotify(): Boolean
    fun post(request: PendingTermuxApproval)
    fun cancel(id: Int)
}

interface TermuxApprovalCoordinator {
    val pending: StateFlow<List<PendingTermuxApproval>>
    suspend fun request(command: PreparedTermuxCommand, timeoutMs: Long): TermuxApprovalResult
    fun resolve(id: Int, approved: Boolean)
    fun open()
    fun close()
}

/**
 * One-shot approval gate for an immutable snapshot of a prepared Termux command.
 * Dispatch only the approvedCommand returned with APPROVED. The approval UI cannot
 * supply or mutate command details when resolving a request.
 */
@Singleton
class TermuxApprovalCoordinatorImpl
    @Inject
    constructor(
        private val notifier: TermuxApprovalNotifier,
    ) : TermuxApprovalCoordinator {
        private data class PendingRequest(
            val command: PreparedTermuxCommand,
            val answer: CompletableDeferred<TermuxApprovalVerdict>,
        )

        private val nextId = AtomicInteger(1)
        private val requests = ConcurrentHashMap<Int, PendingRequest>()
        private val mutablePending = MutableStateFlow<List<PendingTermuxApproval>>(emptyList())

        @Volatile
        private var accepting = false

        override val pending: StateFlow<List<PendingTermuxApproval>> = mutablePending.asStateFlow()

        override suspend fun request(
            command: PreparedTermuxCommand,
            timeoutMs: Long,
        ): TermuxApprovalResult {
            if (!accepting) return TermuxApprovalResult(TermuxApprovalVerdict.CANCELLED)
            if (command.background || timeoutMs <= 0L) {
                return TermuxApprovalResult(TermuxApprovalVerdict.UNAVAILABLE)
            }
            if (!runCatching { notifier.canNotify() }.getOrDefault(false)) {
                return TermuxApprovalResult(TermuxApprovalVerdict.UNAVAILABLE)
            }

            val commandSnapshot = command.copy(
                arguments = command.arguments.toList(),
                background = false,
            )
            val notification = PendingTermuxApproval(
                id = nextId.getAndIncrement(),
                commandId = commandSnapshot.commandId.value,
                summary = commandSnapshot.approvalSummary,
            )
            val answer = CompletableDeferred<TermuxApprovalVerdict>()
            val request = PendingRequest(commandSnapshot, answer)
            requests[notification.id] = request
            if (!accepting) answer.complete(TermuxApprovalVerdict.CANCELLED)
            mutablePending.update { it + notification }

            return try {
                if (!accepting) {
                    answer.complete(TermuxApprovalVerdict.CANCELLED)
                } else if (!notifier.canNotify()) {
                    answer.complete(TermuxApprovalVerdict.UNAVAILABLE)
                } else {
                    notifier.post(notification)
                }

                val verdict =
                    withTimeoutOrNull(timeoutMs) { answer.await() }
                        ?: TermuxApprovalVerdict.TIMED_OUT
                if (verdict == TermuxApprovalVerdict.APPROVED) {
                    TermuxApprovalResult(verdict, request.command)
                } else {
                    TermuxApprovalResult(verdict)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                TermuxApprovalResult(TermuxApprovalVerdict.UNAVAILABLE)
            } finally {
                requests.remove(notification.id)
                mutablePending.update { list -> list.filterNot { it.id == notification.id } }
                runCatching { notifier.cancel(notification.id) }
            }
        }

        override fun resolve(id: Int, approved: Boolean) {
            val request = requests[id]
            if (
                request == null ||
                !request.answer.complete(
                    if (approved) TermuxApprovalVerdict.APPROVED else TermuxApprovalVerdict.DENIED,
                )
            ) {
                runCatching { notifier.cancel(id) }
            }
        }

        override fun open() {
            accepting = true
        }

        override fun close() {
            accepting = false
            requests.values.forEach { it.answer.complete(TermuxApprovalVerdict.CANCELLED) }
        }
    }
