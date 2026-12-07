package com.danielealbano.androidremotecontrolmcp.services.termux.approval

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

object TermuxApprovalIntents {
    const val EXTRA_REQUEST_ID = "termux_approval_request_id"
    const val EXTRA_APPROVED = "termux_approval_approved"

    fun resolve(intent: Intent, coordinator: TermuxApprovalCoordinator) {
        if (!intent.hasExtra(EXTRA_REQUEST_ID) || !intent.hasExtra(EXTRA_APPROVED)) return
        val id = intent.getIntExtra(EXTRA_REQUEST_ID, -1)
        if (id <= 0) return
        coordinator.resolve(id, intent.getBooleanExtra(EXTRA_APPROVED, false))
    }
}

@AndroidEntryPoint
class TermuxApprovalReceiver : BroadcastReceiver() {
    @Inject
    lateinit var coordinator: TermuxApprovalCoordinator

    override fun onReceive(context: Context, intent: Intent) {
        TermuxApprovalIntents.resolve(intent, coordinator)
    }
}
