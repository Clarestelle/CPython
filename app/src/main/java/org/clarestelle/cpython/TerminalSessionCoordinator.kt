package org.clarestelle.cpython

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.clarestelle.cpython.api.PythonExecutionResult
import org.clarestelle.cpython.api.RuntimeDiagnosticLevel
import org.clarestelle.cpython.api.RuntimeDiagnostics
import org.clarestelle.cpython.terminal.TerminalSessionController
import org.clarestelle.cpython.terminal.Utf8StreamDecoder
import java.util.concurrent.CopyOnWriteArrayList

internal data class TerminalSessionSnapshot(
    val output: String,
    val log: String,
    val ready: Boolean,
    val status: String
)

/** Application-scoped PTY owner; UI observers may attach/detach without closing Shell. */
internal class TerminalSessionCoordinator(
    private val diagnostics: RuntimeDiagnostics
) {
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val observers = CopyOnWriteArrayList<(TerminalSessionSnapshot) -> Unit>()
    private val output = StringBuilder()
    // 日誌與 Terminal 顯示結果分開保存，兩者可獨立清空。
    private val log = StringBuilder()
    private val decoder = Utf8StreamDecoder()
    private var started = false
    private var ready = false
    private var status = "正在初始化 Python…"

    private val controller = TerminalSessionController(object : TerminalSessionController.Listener {
        override fun onStarted(processId: Int) {
            diagnostics.record(
                RuntimeDiagnosticLevel.INFO,
                "terminal-pty",
                "session.started",
                "processId=$processId"
            )
            synchronized(lock) {
                ready = true
                // Shell 可用性只供命令控制；狀態列專門顯示 Python Runtime。
            }
            publish()
        }

        override fun onOutput(bytes: ByteArray) {
            appendOutput(decoder.decode(bytes))
        }

        override fun onClosed(exitCode: Int?) {
            diagnostics.record(
                RuntimeDiagnosticLevel.INFO,
                "terminal-pty",
                "session.closed",
                "exitCode=${exitCode ?: "unknown"}"
            )
            appendOutput(decoder.finish())
            synchronized(lock) {
                ready = false
                appendLocked("\n[Shell 已結束] Exit code: ${exitCode ?: "unknown"}\n")
            }
            publish()
        }

        override fun onFailure(failure: Throwable) {
            diagnostics.record(
                RuntimeDiagnosticLevel.ERROR,
                "terminal-pty",
                "session.failed",
                failure.message ?: failure.javaClass.name,
                failure
            )
            Log.e(TAG, "Terminal PTY operation failed.", failure)
            synchronized(lock) {
                ready = false
                appendLocked("\n[Terminal 錯誤] ${failure.message ?: failure.javaClass.simpleName}\n")
            }
            publish()
        }
    })

    fun observe(observer: (TerminalSessionSnapshot) -> Unit): AutoCloseable {
        observers.add(observer)
        mainHandler.post {
            // 取消訂閱後，略過尚未執行的初始快照回呼，避免觸及已停止的 Activity。
            if (observers.contains(observer)) observer(snapshot())
        }
        return AutoCloseable { observers.remove(observer) }
    }

    fun start() {
        val shouldStart = synchronized(lock) {
            if (started) false else {
                started = true
                true
            }
        }
        if (!shouldStart) {
            publish()
            return
        }
        diagnostics.record(RuntimeDiagnosticLevel.INFO, "terminal-pty", "session.start_requested", "Starting interactive shell.")
        try {
            controller.start()
        } catch (failure: Exception) {
            diagnostics.record(
                RuntimeDiagnosticLevel.ERROR,
                "terminal-pty",
                "session.start_failed",
                failure.message ?: failure.javaClass.name,
                failure
            )
            synchronized(lock) {
                ready = false
                appendLocked("\n[Terminal 啟動失敗] ${failure.message ?: failure.javaClass.simpleName}\n")
            }
            Log.e(TAG, "Unable to start Terminal PTY session.", failure)
            publish()
        }
    }

    fun sendCommand(command: String): Boolean {
        if (command.isBlank()) return false
        if (!synchronized(lock) { ready }) {
            diagnostics.record(RuntimeDiagnosticLevel.WARN, "terminal-pty", "command.rejected", "Shell session is not ready.")
            return false
        }
        return runCatching {
            controller.sendText(command + "\n")
            diagnostics.record(
                RuntimeDiagnosticLevel.DEBUG,
                "terminal-pty",
                "command.sent",
                "commandChars=${command.length}"
            )
            true
        }.onFailure { failure ->
            diagnostics.record(
                RuntimeDiagnosticLevel.ERROR,
                "terminal-pty",
                "command.send_failed",
                failure.message ?: failure.javaClass.name,
                failure
            )
            synchronized(lock) {
                appendLocked("\n[Terminal 命令送出失敗] ${failure.message ?: failure.javaClass.simpleName}\n")
            }
            Log.e(TAG, "Unable to send command to Terminal.", failure)
            publish()
        }.getOrDefault(false)
    }

    /** 編輯器與 Terminal 的執行入口共用同一份結果格式與輸出歷史。 */
    fun appendPythonExecutionResult(result: PythonExecutionResult, context: Context) {
        appendPythonOutput(buildString {
            append("\n[Python 執行結果]\n")
            when {
                result.wasCancelled -> append("執行取消\n")
                result.exitCode == 0 -> append("執行完成\n")
                else -> append("執行失敗 · Exit code ${result.exitCode}\n")
            }
            if (result.standardOutput.isNotEmpty()) append(result.standardOutput)
            if (result.standardError.isNotEmpty()) {
                if (result.standardOutput.isNotEmpty()) append("\n")
                append(context.getString(R.string.stderr_label))
                append("\n")
                append(result.standardError)
            }
            if (result.standardOutput.isEmpty() && result.standardError.isEmpty()) {
                append(context.getString(R.string.output_empty))
            }
            append("\n")
            append(context.getString(R.string.exit_code_label, result.exitCode))
            append("\n")
            // 耗時固定位於整段輸出的最後一行。
            append("耗時：${result.durationMillis} ms\n")
        })
    }

    /** Python 執行結果直接進入 Terminal 的同一份輸出歷史，不另建 Editor Output 面板。 */
    fun appendPythonOutput(value: String) {
        if (value.isEmpty()) return
        appendOutput(value)
    }

    /** 只清除 Terminal 畫面結果，不動日誌記錄。 */
    fun clearOutput() {
        synchronized(lock) { output.setLength(0) }
        publish()
    }

    /** 只清除日誌記錄，不動 Terminal 畫面結果。 */
    fun clearLog() {
        synchronized(lock) { log.setLength(0) }
        publish()
    }

    fun currentLog(): String = synchronized(lock) { log.toString() }

    /** 將診斷事件追加到日誌，不污染 Terminal 畫面輸出。 */
    fun appendDiagnosticLog(value: String) {
        if (value.isEmpty()) return
        synchronized(lock) {
            log.append(value)
            if (log.length > MAX_LOG_CHARS) {
                log.delete(0, log.length - MAX_LOG_CHARS)
            }
        }
        publish()
    }

    /** Process recreation restores Terminal output only when this live Application has no output yet. */
    fun restoreOutput(restoredOutput: String, restoredStatus: String) {
        synchronized(lock) {
            if (output.isEmpty() && !started) {
                output.append(restoredOutput)
                if (restoredStatus.isNotBlank()) status = restoredStatus
            }
        }
        publish()
    }

    /** Process restart rehydrates persisted diagnostic events without restoring Terminal output. */
    fun restoreDiagnosticLog(restoredLog: String) {
        synchronized(lock) {
            if (restoredLog.isNotEmpty() && !started) {
                // 舊程序的持久化事件放前面；本次啟動期間的新事件保留在後面。
                val currentEvents = log.toString()
                log.setLength(0)
                log.append(restoredLog)
                log.append(currentEvents)
                if (log.length > MAX_LOG_CHARS) log.delete(0, log.length - MAX_LOG_CHARS)
            }
        }
        publish()
    }

    /** 日誌獨立還原；不受 Terminal 結果是否已清空影響。 */
    fun restoreLog(restoredLog: String) {
        synchronized(lock) {
            if (restoredLog.isNotEmpty() && !started) {
                val currentEvents = log.toString()
                log.setLength(0)
                log.append(restoredLog)
                log.append(currentEvents)
                if (log.length > MAX_LOG_CHARS) log.delete(0, log.length - MAX_LOG_CHARS)
            }
        }
        publish()
    }

    private fun appendOutput(value: String) {
        if (value.isEmpty()) return
        synchronized(lock) { appendLocked(value) }
        publish()
    }

    private fun appendLocked(value: String) {
        output.append(value)
        if (output.length > MAX_OUTPUT_CHARS) {
            output.delete(0, output.length - MAX_OUTPUT_CHARS)
        }
        // PTY/Shell/Python output is intentionally excluded from the diagnostics log.
    }

    /** Python Runtime 狀態列的唯一資料來源；Shell ready 不覆蓋此狀態。 */
    fun setRuntimeStatus(value: String) {
        synchronized(lock) { status = value }
        publish()
    }

    fun currentSnapshot(): TerminalSessionSnapshot = snapshot()

    private fun snapshot(): TerminalSessionSnapshot = synchronized(lock) {
        TerminalSessionSnapshot(output.toString(), log.toString(), ready, status)
    }

    private fun publish() {
        val current = snapshot()
        mainHandler.post {
            observers.forEach { observer ->
                runCatching { observer(current) }
                    .onFailure { failure -> Log.e(TAG, "Terminal UI observer failed.", failure) }
            }
        }
    }

    private companion object {
        const val TAG = "CPythonTerminalSession"
        const val MAX_OUTPUT_CHARS = 12_000_000
        const val MAX_LOG_CHARS = 12_000_000
    }
}
