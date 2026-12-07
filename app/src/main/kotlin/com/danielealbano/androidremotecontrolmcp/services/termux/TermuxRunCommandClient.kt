package com.danielealbano.androidremotecontrolmcp.services.termux

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Minimal Java/Kotlin client for Termux exported RunCommandService.
 * It deliberately does not use android_shell_* or Shizuku/SU.
 */
@Singleton
class TermuxRunCommandClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatcher: TermuxRunCommandResultDispatcher,
) {
    suspend fun execute(
        commandPath: String,
        arguments: List<String>,
        workdir: String? = null,
        stdin: String? = null,
        background: Boolean = false,
        timeoutMs: Long = DEFAULT_CALLBACK_TIMEOUT_MS,
    ): TermuxRunCommandResult {
        require(commandPath.startsWith("/")) { "Termux command path must be absolute" }
        require(timeoutMs in 1L..MAX_CALLBACK_TIMEOUT_MS) { "Invalid Termux callback timeout" }

        if (ContextCompat.checkSelfPermission(context, RUN_COMMAND_PERMISSION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw TermuxRunCommandException(
                TermuxRunCommandException.Kind.PERMISSION,
                "RUN_COMMAND permission has not been granted to this app. Grant it in Android Settings > Apps > " +
                    "ARCMCP FOSS Debug > Permissions > Additional permissions > Run commands in Termux environment.",
            )
        }

        val executionId = UUID.randomUUID().toString()

        return awaitRegisteredTermuxResult(
            dispatcher = dispatcher,
            executionId = executionId,
            timeoutMs = timeoutMs,
            createCallback = {
                val callbackIntent = Intent(context, TermuxRunCommandResultReceiver::class.java)
                    .setAction("${context.packageName}.TERMUX_RESULT.$executionId")
                    .putExtra(TermuxRunCommandResultReceiver.EXTRA_EXECUTION_ID, executionId)

                val pendingFlags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

                PendingIntent.getBroadcast(
                    context,
                    executionId.hashCode(),
                    callbackIntent,
                    pendingFlags,
                )
            },
            dispatch = { callback ->
                val serviceIntent = Intent(ACTION_RUN_COMMAND)
                    .setClassName(TERMUX_PACKAGE, RUN_COMMAND_SERVICE)
                    .putExtra(EXTRA_COMMAND_PATH, commandPath)
                    .putExtra(EXTRA_ARGUMENTS, arguments.toTypedArray())
                    .putExtra(EXTRA_BACKGROUND, background)
                    .putExtra(EXTRA_PENDING_INTENT, callback)

                if (workdir != null) serviceIntent.putExtra(EXTRA_WORKDIR, workdir)
                if (stdin != null) serviceIntent.putExtra(EXTRA_STDIN, stdin)

                val started = context.startService(serviceIntent)
                if (started == null) {
                    throw TermuxRunCommandException(
                        TermuxRunCommandException.Kind.DISPATCH,
                        "Android did not start Termux RunCommandService. Check that Termux is installed and enabled.",
                    )
                }
            },
        )
    }

    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
        const val RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
        const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"

        const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
        const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        const val EXTRA_STDIN = "com.termux.RUN_COMMAND_STDIN"
        const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"
        const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"

        private const val DEFAULT_CALLBACK_TIMEOUT_MS = 90_000L
        private const val MAX_CALLBACK_TIMEOUT_MS = 10 * 60_000L
    }
}

/**
 * Owns the registration and callback lifetime.
 * Keeping this boundary separate makes setup failures and coroutine cancellation testable.
 */
internal suspend fun awaitRegisteredTermuxResult(
    dispatcher: TermuxRunCommandResultDispatcher,
    executionId: String,
    timeoutMs: Long,
    createCallback: () -> PendingIntent,
    dispatch: (PendingIntent) -> Unit,
): TermuxRunCommandResult {
    var registered = false
    var callback: PendingIntent? = null

    try {
        val resultDeferred = dispatcher.register(executionId)
        registered = true

        callback = createCallback()
        dispatch(callback)

        val result = withTimeout(timeoutMs) { resultDeferred.await() }

        if (result.internalErrorCode != RESULT_OK) {
            throw TermuxRunCommandException(
                TermuxRunCommandException.Kind.TERMUX,
                result.internalErrorMessage?.takeIf(String::isNotBlank)
                    ?: "Termux reported an internal RUN_COMMAND error (${result.internalErrorCode}).",
            )
        }

        if (result.exitCode == null) {
            throw TermuxRunCommandException(
                TermuxRunCommandException.Kind.RESULT,
                "Termux returned a result bundle without an exit code.",
            )
        }

        return result
    } catch (e: TermuxRunCommandException) {
        throw e
    } catch (e: TimeoutCancellationException) {
        throw TermuxRunCommandException(
            TermuxRunCommandException.Kind.TIMEOUT,
            "Timed out waiting for Termux RUN_COMMAND result. The remote command may still be running.",
            e,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SecurityException) {
        throw TermuxRunCommandException(
            TermuxRunCommandException.Kind.PERMISSION,
            "Android refused the Termux RUN_COMMAND request. Verify the app permission and Termux allow-external-apps setting.",
            e,
        )
    } catch (e: Exception) {
        throw TermuxRunCommandException(
            TermuxRunCommandException.Kind.DISPATCH,
            "Could not dispatch command to Termux: ${e.message ?: e.javaClass.simpleName}",
            e,
        )
    } finally {
        if (registered) dispatcher.remove(executionId)
        callback?.let { runCatching { it.cancel() } }
    }
}

private const val RESULT_OK = -1

class TermuxRunCommandException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Kind {
        PERMISSION,
        DISPATCH,
        TERMUX,
        RESULT,
        TIMEOUT,
    }
}
