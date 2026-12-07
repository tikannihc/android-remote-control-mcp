package com.danielealbano.androidremotecontrolmcp.services.termux.approval

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.danielealbano.androidremotecontrolmcp.McpApplication
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.utils.PermissionUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

private const val NOTIFICATION_TAG = "termux_approval"

class TermuxApprovalNotifierImpl
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) : TermuxApprovalNotifier {
        override fun canNotify(): Boolean {
            val manager = NotificationManagerCompat.from(context)
            val importance =
                manager.getNotificationChannel(McpApplication.TERMUX_APPROVAL_CHANNEL_ID)?.importance
            return PermissionUtils.isNotificationPermissionGranted(context) &&
                manager.areNotificationsEnabled() &&
                importance != null &&
                importance != NotificationManager.IMPORTANCE_NONE
        }

        override fun post(request: PendingTermuxApproval) {
            if (
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_TAG,
                request.id,
                build(request),
            )
        }

        override fun cancel(id: Int) {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, id)
        }

        private fun build(request: PendingTermuxApproval): Notification {
            val title = context.getString(R.string.termux_approval_notification_title)
            val publicVersion =
                NotificationCompat.Builder(context, McpApplication.TERMUX_APPROVAL_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .build()

            return NotificationCompat.Builder(context, McpApplication.TERMUX_APPROVAL_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(request.commandId)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(
                            context.getString(
                                R.string.termux_approval_notification_details,
                                request.commandId,
                                request.displaySummary,
                            ),
                        ),
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setDeleteIntent(decisionIntent(request.id, approved = false))
                .addAction(action(request.id, approved = true))
                .addAction(action(request.id, approved = false))
                .build()
        }

        private fun action(id: Int, approved: Boolean): NotificationCompat.Action {
            val label =
                context.getString(
                    if (approved) R.string.termux_approval_approve
                    else R.string.termux_approval_deny,
                )
            return NotificationCompat.Action.Builder(
                R.drawable.ic_notification,
                label,
                decisionIntent(id, approved),
            ).setAuthenticationRequired(true).build()
        }

        private fun decisionIntent(id: Int, approved: Boolean): PendingIntent {
            val intent =
                Intent(context, TermuxApprovalReceiver::class.java)
                    .setData(
                        Uri.parse(
                            "termux-approval://request/$id/${if (approved) "approve" else "deny"}",
                        ),
                    )
                    .putExtra(TermuxApprovalIntents.EXTRA_REQUEST_ID, id)
                    .putExtra(TermuxApprovalIntents.EXTRA_APPROVED, approved)

            return PendingIntent.getBroadcast(
                context,
                id * 2 + if (approved) 1 else 0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
