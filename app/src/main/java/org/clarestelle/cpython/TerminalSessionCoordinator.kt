package org.clarestelle.cpython

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.clarestelle.cpython.terminal.TerminalSessionController
import org.clarestelle.cpython.terminal.Utf8StreamDecoder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

internal data class TerminalSessionSnapshot(
    val output: String,
    val ready: Boolean,
    val status: String
)

/** Application-scoped PTY owner; UI observers may attach/detach without closing Shell. */
internal class TerminalSessionCoordinator {
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val observers = CopyOnWriteArrayList<(TerminalSessionSnapshot) -> Unit>()
    private val output = StringBuilder()
    private val decoder = Utf8StreamDecoder()
    private var started = false
    private var ready = false
    private var status = "正在啟動互動式 Shell…"
    @Volatile private var stateStore: ActivityStateStore? = null

    /**
     * 由 Application 在首次使用前設定持久化位置，保留既有無參數建構子。
     * 重複設定不會覆蓋已載入的狀態。
     */
    fun configurePersistence(filesDirectory: File) {
        if (stateStore != null) return
        val store = ActivityStateStore(filesDirectory, TERMINAL_STATE_FILE)
        synchronized(lock) {
            if (stateStore != null) return
            stateStore = store
        }
        runCatching { store.restore() }
            .onSuccess { saved ->
                if (saved != null) {
                    synchronized(lock) {
                        if (output.isEmpty() && !started) {
                            output.append(saved.output)
                            status = "已恢復終端歷史；Shell 尚未啟動。"
                        }
                    }
                    publish()
                }
            }
            .onFailure { failure ->
                Log.e(TAG, "Unable to restore persisted Terminal history.", failure)
            }
    }

    private val controller = TerminalSessionController(object : TerminalSessionController.Listener {
        override fun onStarted(processId: Int) {
            synchronized(lock) {
                ready = true
                status = "Shell 已就緒 · PID $processId"
            }
            publish()
        }

        override fun onOutput(bytes: ByteArray) {
            appendOutput(decoder.decode(bytes))
        }

        override fun onClosed(exitCode: Int?) {
            appendOutput(decoder.finish())
            synchronized(lock) {
                ready = false
                status = "Shell 已結束：${exitCode ?: "unknown"}"
            }
            publish()
        }

        override fun onFailure(failure: Throwable) {
            Log.e(TAG, "Terminal PTY operation failed.", failure)
            synchronized(lock) {
                ready = false
                status = "Terminal 錯誤：${failure.message ?: failure.javaClass.simpleName}"
                appendLocked("\n[Terminal 錯誤] ${failure.message ?: failure.javaClass.simpleName}\n")
            }
            publish()
        }
    })

    fun observe(observer: (TerminalSessionSnapshot) -> Unit): AutoCloseable {
        observers.add(observer)
        mainHandler.post { observer(snapshot()) }
        return AutoCloseable { observers.remove(observer) }
    }

    fun start() {
        val shouldStart = synchronized(lock) {
            if (started) false else {
                started = true
                status = "正在啟動互動式 Shell…"
                true
            }
        }
        if (!shouldStart) {
            publish()
            return
        }
        try {
            controller.start()
        } catch (failure: Exception) {
            synchronized(lock) {
                ready = false
                status = "Terminal 啟動失敗：${failure.message ?: failure.javaClass.simpleName}"
                appendLocked("\n${status}\n")
            }
            Log.e(TAG, "Unable to start Terminal PTY session.", failure)
            publish()
        }
    }

    fun sendCommand(command: String): Boolean {
        if (command.isBlank()) return false
        if (!synchronized(lock) { ready }) return false
        return runCatching {
            controller.sendText(command + "\n")
            true
        }.onFailure { failure ->
            synchronized(lock) {
                status = "Terminal 命令送出失敗：${failure.message ?: failure.javaClass.simpleName}"
            }
            Log.e(TAG, "Unable to send command to Terminal.", failure)
            publish()
        }.getOrDefault(false)
    }

    fun clearOutput() {
        synchronized(lock) { output.setLength(0) }
        publish()
    }

    /** Process recreation restores history only when this live Application has no output yet. */
    fun restoreOutput(restoredOutput: String, restoredStatus: String) {
        synchronized(lock) {
            if (output.isEmpty() && !started) {
                output.append(restoredOutput)
                if (restoredStatus.isNotBlank()) status = restoredStatus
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
    }

    /** Python stdout/stderr/例外統一進入 Terminal 的共用輸出流。 */
    fun appendPythonOutput(value: String) {
        if (value.isEmpty()) return
        val entry = buildString {
            append("\n[Python 執行]\n")
            append(value)
            if (!value.endsWith("\n")) append('\n')
        }
        synchronized(lock) { appendLocked(entry) }
        publish()
    }

    /** 舊版 Editor 曾把 Shell 與 Python 混存在同一輸出欄；保留原文並明確標示。 */
    fun importLegacyOutput(value: String) {
        if (value.isBlank()) return
        synchronized(lock) {
            if (output.isEmpty() && !started) {
                appendLocked("[舊版混合輸出紀錄：來源無法可靠區分]\n")
                appendLocked(value)
                if (!value.endsWith("\n")) appendLocked("\n")
            }
        }
        publish()
    }

    /** 在 Activity 離開前保存共用輸出歷史；寫入失敗會回報呼叫端。 */
    fun persist() {
        val store = checkNotNull(stateStore) {
            "Terminal persistence has not been configured by CpythonApplication."
        }
        val current = snapshot()
        store.save(source = "", output = current.output, status = current.status)
    }

    fun currentSnapshot(): TerminalSessionSnapshot = snapshot()

    private fun snapshot(): TerminalSessionSnapshot = synchronized(lock) {
        TerminalSessionSnapshot(output.toString(), ready, status)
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
        const val TERMINAL_STATE_FILE = "terminal-state-v1.bin"
    }
}
