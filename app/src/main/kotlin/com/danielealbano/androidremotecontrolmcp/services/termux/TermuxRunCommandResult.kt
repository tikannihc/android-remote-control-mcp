package com.danielealbano.androidremotecontrolmcp.services.termux

import android.os.Bundle

/** Parsed result of a Termux RUN_COMMAND callback. */
data class TermuxRunCommandResult(
    val stdout: String,
    val stderr: String?,
    val exitCode: Int?,
    val internalErrorCode: Int?,
    val internalErrorMessage: String?,
    val stdoutOriginalLength: Long?,
    val stderrOriginalLength: Long?,
) {
    val stdoutTruncated: Boolean
        get() = stdoutOriginalLength?.let { it > stdout.length } ?: false

    val stderrTruncated: Boolean
        get() = stderrOriginalLength?.let { it > (stderr?.length ?: 0) } ?: false

    companion object {
        private const val KEY_STDOUT = "stdout"
        private const val KEY_STDERR = "stderr"
        private const val KEY_EXIT_CODE = "exitCode"
        private const val KEY_ERROR = "err"
        private const val KEY_ERROR_MESSAGE = "errmsg"
        private const val KEY_STDOUT_LENGTH = "stdout_original_length"
        private const val KEY_STDERR_LENGTH = "stderr_original_length"

        fun fromBundle(bundle: Bundle): TermuxRunCommandResult =
            TermuxRunCommandResult(
                stdout = bundle.getString(KEY_STDOUT).orEmpty(),
                stderr = bundle.getString(KEY_STDERR),
                exitCode = if (bundle.containsKey(KEY_EXIT_CODE)) bundle.getInt(KEY_EXIT_CODE) else null,
                internalErrorCode = if (bundle.containsKey(KEY_ERROR)) bundle.getInt(KEY_ERROR) else null,
                internalErrorMessage = bundle.getString(KEY_ERROR_MESSAGE),
                stdoutOriginalLength = bundle.longValueOrNull(KEY_STDOUT_LENGTH),
                stderrOriginalLength = bundle.longValueOrNull(KEY_STDERR_LENGTH),
            )

        fun missingBundle(): TermuxRunCommandResult =
            TermuxRunCommandResult(
                stdout = "",
                stderr = null,
                exitCode = null,
                internalErrorCode = null,
                internalErrorMessage = "Termux callback did not contain the result bundle.",
                stdoutOriginalLength = null,
                stderrOriginalLength = null,
            )

        @Suppress("DEPRECATION")
        private fun Bundle.longValueOrNull(key: String): Long? {
            if (!containsKey(key)) return null
            return when (val value = get(key)) {
                is Number -> value.toLong()
                is String -> value.toLongOrNull()
                else -> null
            }
        }
    }
}
