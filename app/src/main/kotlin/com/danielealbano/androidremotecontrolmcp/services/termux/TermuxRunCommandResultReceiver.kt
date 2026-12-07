package com.danielealbano.androidremotecontrolmcp.services.termux

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Receives the one-shot PendingIntent callback sent by Termux RunCommandService.
 * The PendingIntent is created by our app and is the capability Termux uses to return
 * the command result. The receiver is not exported for arbitrary third-party broadcasts.
 */
@AndroidEntryPoint
class TermuxRunCommandResultReceiver : BroadcastReceiver() {
    @Inject lateinit var dispatcher: TermuxRunCommandResultDispatcher

    override fun onReceive(context: Context, intent: Intent) {
        val executionId = intent.getStringExtra(EXTRA_EXECUTION_ID) ?: return
        val bundle = intent.getBundleExtra(TERMUX_RESULT_BUNDLE)
        if (bundle == null) dispatcher.completeMissing(executionId) else dispatcher.complete(executionId, bundle)
    }

    companion object {
        const val EXTRA_EXECUTION_ID = "arcmcp.termux.execution_id"
        const val TERMUX_RESULT_BUNDLE = "result"
    }
}

/** Delivers callback results to the coroutine waiting for the matching execution ID. */
@javax.inject.Singleton
class TermuxRunCommandResultDispatcher @Inject constructor() {
    private val pending = java.util.concurrent.ConcurrentHashMap<
        String,
        kotlinx.coroutines.CompletableDeferred<TermuxRunCommandResult>
    >()

    fun register(executionId: String): kotlinx.coroutines.Deferred<TermuxRunCommandResult> {
        val deferred = kotlinx.coroutines.CompletableDeferred<TermuxRunCommandResult>()
        check(pending.putIfAbsent(executionId, deferred) == null) {
            "Duplicate Termux execution ID"
        }
        return deferred
    }

    fun complete(executionId: String, bundle: Bundle) {
        pending.remove(executionId)?.complete(TermuxRunCommandResult.fromBundle(bundle))
    }

    fun completeMissing(executionId: String) {
        pending.remove(executionId)?.complete(TermuxRunCommandResult.missingBundle())
    }

    fun remove(executionId: String) {
        pending.remove(executionId)
    }
}
