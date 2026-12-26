package org.clarestelle.cpython

import android.util.Log
import org.clarestelle.cpython.api.RuntimeDiagnosticLevel
import org.clarestelle.cpython.api.RuntimeDiagnostics
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * App-scoped structured diagnostics sink.
 *
 * Log entries deliberately record operation metadata, not Python source, stdout/stderr,
 * shell command contents, environment values, or package credentials.
 */
internal class AppDiagnosticsLogger(storageRoot: File) : RuntimeDiagnostics {
    private val lock = Any()
    private val directory = File(storageRoot, DIRECTORY_NAME)
    private val logFile = File(directory, FILE_NAME)
    private val backupFile = File(directory, BACKUP_NAME)
    @Volatile private var sink: ((String) -> Unit)? = null

    init {
        // 每次建立新的 Application logger 都代表新程序工作階段，覆寫上一輪日誌。
        beginNewSession()
    }

    fun setSink(value: ((String) -> Unit)?) {
        sink = value
    }

    /** 舊工作階段不再還原；每次啟動都從空白日誌開始。 */
    fun restoreExisting(): String? = null

    private fun beginNewSession() {
        synchronized(lock) {
            if (!directory.exists() && !directory.mkdirs()) {
                throw IllegalStateException("Unable to create diagnostics directory: $directory")
            }
            check(directory.isDirectory && directory.canRead() && directory.canWrite()) {
                "Diagnostics directory is not readable and writable: $directory"
            }
            if (backupFile.exists() && !backupFile.delete()) {
                throw IllegalStateException("Unable to remove previous diagnostics backup: $backupFile")
            }
            FileOutputStream(logFile, false).use { stream -> stream.fd.sync() }
            check(logFile.isFile && logFile.length() == 0L) {
                "New diagnostics log was not truncated successfully: $logFile"
            }
        }
    }

    override fun record(
        level: RuntimeDiagnosticLevel,
        component: String,
        event: String,
        message: String,
        failure: Throwable?
    ) {
        val entry = formatEntry(level, component, event, message, failure)
        synchronized(lock) {
            try {
                if (!directory.exists() && !directory.mkdirs()) {
                    throw IllegalStateException("Unable to create diagnostics directory: $directory")
                }
                val bytes = entry.toByteArray(Charsets.UTF_8)
                require(bytes.size.toLong() <= MAX_ENTRY_BYTES) {
                    "A diagnostic entry exceeds the maximum size of $MAX_ENTRY_BYTES bytes."
                }
                if (logFile.exists() && logFile.length() + bytes.size > MAX_LOG_BYTES) {
                    if (backupFile.exists() && !backupFile.delete()) {
                        throw IllegalStateException("Unable to remove previous diagnostics backup: $backupFile")
                    }
                    if (!logFile.renameTo(backupFile)) {
                        throw IllegalStateException("Unable to rotate diagnostics log: $logFile")
                    }
                }
                logFile.appendBytes(bytes)
                check(logFile.isFile && logFile.length() > 0L && logFile.length() <= MAX_LOG_BYTES) {
                    "Diagnostics log file verification failed: $logFile"
                }
            } catch (storageFailure: Exception) {
                Log.e(TAG, "Unable to persist diagnostic event $component.$event to $logFile.", storageFailure)
            }
        }
        // UI mirror is independent of file persistence and never receives raw execution content.
        try {
            sink?.invoke(entry)
        } catch (sinkFailure: Exception) {
            Log.e(TAG, "Unable to publish diagnostic event $component.$event to the log viewer.", sinkFailure)
        }
    }

    fun clear() {
        synchronized(lock) {
            if (logFile.exists() && !logFile.delete()) {
                throw IllegalStateException("Unable to clear diagnostics log: $logFile")
            }
            if (backupFile.exists() && !backupFile.delete()) {
                throw IllegalStateException("Unable to clear diagnostics backup: $backupFile")
            }
            check(!logFile.exists() && !backupFile.exists()) {
                "Diagnostics log clear verification failed."
            }
        }
    }

    private fun formatEntry(
        level: RuntimeDiagnosticLevel,
        component: String,
        event: String,
        message: String,
        failure: Throwable?
    ): String {
        val timestamp = SimpleDateFormat(TIMESTAMP_PATTERN, Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        val safeComponent = sanitize(component).take(MAX_FIELD_CHARS)
        val safeEvent = sanitize(event).take(MAX_FIELD_CHARS)
        val safeMessage = sanitize(message).take(MAX_MESSAGE_CHARS)
        val stack = failure?.let { throwable ->
            StringWriter().also { writer ->
                PrintWriter(writer).use { throwable.printStackTrace(it) }
            }.toString().let(::sanitize).take(MAX_STACK_CHARS)
        }.orEmpty()
        return buildString {
            append(timestamp)
            append(" [")
            append(level.name)
            append("] ")
            append(safeComponent)
            append('.')
            append(safeEvent)
            append(" - ")
            append(safeMessage)
            append('\n')
            if (stack.isNotEmpty()) {
                append(stack)
                if (!stack.endsWith('\n')) append('\n')
            }
        }
    }

    private fun sanitize(value: String): String {
        var safe = value
        safe = SECRET_ASSIGNMENT.replace(safe) { match -> match.groupValues[1] + "[REDACTED]" }
        safe = BEARER_TOKEN.replace(safe, "Bearer [REDACTED]")
        safe = URL_QUERY_VALUE.replace(safe) { match -> match.groupValues[1] + "[REDACTED]" }
        return safe
    }

    private companion object {
        const val TAG = "CPythonDiagnostics"
        const val DIRECTORY_NAME = "diagnostics"
        const val FILE_NAME = "app-diagnostics.log"
        const val BACKUP_NAME = "app-diagnostics.log.1"
        const val TIMESTAMP_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
        const val MAX_LOG_BYTES = 2L * 1024L * 1024L
        const val MAX_ENTRY_BYTES = 64L * 1024L
        const val MAX_FIELD_CHARS = 96
        const val MAX_MESSAGE_CHARS = 4_096
        const val MAX_STACK_CHARS = 48_000
        val SECRET_ASSIGNMENT = Regex(
            "(?i)(\\b(?:password|passwd|token|secret|api[_-]?key|authorization)\\b\\s*[:=]\\s*)([^\\s,;]+)"
        )
        val BEARER_TOKEN = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/-]+=*")
        val URL_QUERY_VALUE = Regex("([?&][^=\\s&]+)=([^&\\s]+)")
    }
}
