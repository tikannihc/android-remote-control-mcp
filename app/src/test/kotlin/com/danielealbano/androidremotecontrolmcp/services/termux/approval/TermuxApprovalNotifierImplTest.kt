package com.danielealbano.androidremotecontrolmcp.services.termux.approval

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.danielealbano.androidremotecontrolmcp.McpApplication
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.utils.PermissionUtils
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals

@DisplayName("TermuxApprovalNotifierImpl")
class TermuxApprovalNotifierImplTest {
    private val context = mockk<Context>(relaxed = true)
    private val manager = mockk<NotificationManagerCompat>(relaxed = true)
    private val channel = mockk<NotificationChannel>()
    private val notification = mockk<Notification>(relaxed = true)
    private val notifier = TermuxApprovalNotifierImpl(context)

    @BeforeEach
    fun setUp() {
        mockkObject(PermissionUtils)
        mockkStatic(ContextCompat::class, NotificationManagerCompat::class, PendingIntent::class)
        mockkConstructor(NotificationCompat.Builder::class)
        mockkConstructor(Intent::class)
        every { anyConstructed<Intent>().setData(any()) } answers {
            self as Intent
        }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<Int>()) } answers {
            self as Intent
        }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<Boolean>()) } answers {
            self as Intent
        }

        every { NotificationManagerCompat.from(any()) } returns manager
        every { PermissionUtils.isNotificationPermissionGranted(any()) } returns true
        every { manager.areNotificationsEnabled() } returns true
        every {
            manager.getNotificationChannel(McpApplication.TERMUX_APPROVAL_CHANNEL_ID)
        } returns channel
        every { channel.importance } returns NotificationManager.IMPORTANCE_HIGH
        every { anyConstructed<NotificationCompat.Builder>().build() } returns notification
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { context.getString(R.string.termux_approval_notification_title) } returns "Approve Termux command?"
        every {
            context.getString(R.string.termux_approval_notification_details, *anyVararg())
        } returns "Command details"
        every { context.getString(R.string.termux_approval_approve) } returns "Approve"
        every { context.getString(R.string.termux_approval_deny) } returns "Deny"
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    private fun permission(granted: Boolean) {
        val result =
            if (granted) PackageManager.PERMISSION_GRANTED
            else PackageManager.PERMISSION_DENIED
        every { ContextCompat.checkSelfPermission(any(), Manifest.permission.POST_NOTIFICATIONS) } returns result
    }

    @Test
    fun `can notify when permission app notifications and channel are enabled`() {
        assertEquals(true, notifier.canNotify())
    }

    @Test
    fun `cannot notify without notification permission`() {
        every { PermissionUtils.isNotificationPermissionGranted(any()) } returns false

        assertEquals(false, notifier.canNotify())
    }

    @Test
    fun `cannot notify when app notifications are disabled`() {
        every { manager.areNotificationsEnabled() } returns false

        assertEquals(false, notifier.canNotify())
    }

    @Test
    fun `cannot notify when channel is missing`() {
        every {
            manager.getNotificationChannel(McpApplication.TERMUX_APPROVAL_CHANNEL_ID)
        } returns null

        assertEquals(false, notifier.canNotify())
    }

    @Test
    fun `cannot notify when channel is disabled`() {
        every { channel.importance } returns NotificationManager.IMPORTANCE_NONE

        assertEquals(false, notifier.canNotify())
    }

    @Test
    fun `post sends notification when permission is granted`() {
        permission(granted = true)
        val request = PendingTermuxApproval(
            id = 42,
            commandId = "git_status",
            summary = "Git status: projects/example",
        )

        notifier.post(request)

        verify(exactly = 1) {
            manager.notify("termux_approval", 42, notification)
        }
        verify(exactly = 3) { PendingIntent.getBroadcast(any(), any(), any(), any()) }
    }

    @Test
    fun `post does nothing without notification permission`() {
        permission(granted = false)

        notifier.post(
            PendingTermuxApproval(
                id = 43,
                commandId = "read_file",
                summary = "Read file: notes.txt",
            ),
        )

        verify(exactly = 0) { manager.notify(any<String>(), any<Int>(), any()) }
    }

    @Test
    fun `cancel removes notification by tag and id`() {
        notifier.cancel(42)

        verify(exactly = 1) {
            manager.cancel("termux_approval", 42)
        }
    }
}
