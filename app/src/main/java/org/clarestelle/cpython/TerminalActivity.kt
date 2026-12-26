package org.clarestelle.cpython

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/** 獨立 Terminal 頁面；PTY 由 Application 持有，Activity 僅訂閱 UI。 */
class TerminalActivity : Activity() {
    private val terminalCoordinator by lazy {
        (application as CpythonApplication).terminalSessionCoordinator
    }
    private val terminalStateStore by lazy {
        ActivityStateStore(filesDir, TERMINAL_STATE_FILE)
    }
    private val terminalLogStateStore by lazy {
        ActivityStateStore(filesDir, TERMINAL_LOG_STATE_FILE)
    }
    private var destroyed = false
    private var terminalSubscription: AutoCloseable? = null
    private var lastRenderedOutput = ""
    private var latestEditorSource = ""
    private var latestWorkingDirectory = ""
    private var executionRunning = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var statusView: TextView
    private lateinit var outputView: TerminalTextView
    private lateinit var terminalCommandInput: android.widget.EditText
    private lateinit var sendTerminalCommandButton: ImageButton
    private lateinit var runPythonButton: ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        latestEditorSource = intent.getStringExtra(EXTRA_SOURCE).orEmpty()
        latestWorkingDirectory = intent.getStringExtra(EXTRA_WORKING_DIRECTORY).orEmpty()
        buildContent()
        if (savedInstanceState?.getBoolean(STATE_FILE_SAVED, false) == true) {
            runCatching { terminalStateStore.restore() }
                .onSuccess { snapshot ->
                    if (snapshot != null) {
                        terminalCoordinator.restoreOutput(snapshot.output, snapshot.status)
                    }
                }
                .onFailure { failure ->
                    (application as CpythonApplication).diagnosticsLogger.record(
                        org.clarestelle.cpython.api.RuntimeDiagnosticLevel.ERROR,
                        "terminal-state",
                        "output.restore_failed",
                        failure.message ?: failure.javaClass.name,
                        failure
                    )
                    Log.e(TAG, "Unable to restore Terminal output.", failure)
                    runCatching { terminalStateStore.clear() }
                }
            var restoredLogState = false
            runCatching { terminalLogStateStore.restore() }
                .onSuccess { snapshot ->
                    if (snapshot != null) {
                        terminalCoordinator.restoreLog(snapshot.output)
                        restoredLogState = true
                    }
                }
                .onFailure { failure ->
                    (application as CpythonApplication).diagnosticsLogger.record(
                        org.clarestelle.cpython.api.RuntimeDiagnosticLevel.ERROR,
                        "terminal-state",
                        "log.restore_failed",
                        failure.message ?: failure.javaClass.name,
                        failure
                    )
                    Log.e(TAG, "Unable to restore Terminal log history.", failure)
                    runCatching { terminalLogStateStore.clear() }
                }
            if (!restoredLogState) {
                (application as CpythonApplication).diagnosticsLogger.restoreExisting()
                    ?.let(terminalCoordinator::restoreDiagnosticLog)
            }
        } else {
            (application as CpythonApplication).diagnosticsLogger.restoreExisting()
                ?.let(terminalCoordinator::restoreDiagnosticLog)
        }
        terminalSubscription = terminalCoordinator.observe { snapshot ->
            if (destroyed) return@observe
            // 增量追加保留 TerminalTextView 的 ANSI/UTF-8 畫面狀態；清空或截斷才完整重建。
            if (snapshot.output.startsWith(lastRenderedOutput)) {
                val appended = snapshot.output.substring(lastRenderedOutput.length)
                if (appended.isNotEmpty()) outputView.appendTerminalText(appended)
            } else {
                outputView.replaceTerminalText(snapshot.output)
            }
            lastRenderedOutput = snapshot.output
            renderRuntimeStatus(snapshot.status)
            outputView.highlightLastElapsedDuration()
            sendTerminalCommandButton.isEnabled = snapshot.ready
            updateRunPythonButton(snapshot.status)
            val parent = outputView.parent as? android.widget.ScrollView
            parent?.post { parent.fullScroll(android.view.View.FOCUS_DOWN) }
        }
        terminalCoordinator.start()
    }

    private fun buildContent() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // 縮減頁面外圍空白，讓終端輸出取得更多垂直與水平空間。
            // 與 Editor 使用相同 8dp 左右邊界，確保右上角執行鍵水平對齊。
            setPadding(dp(8), 0, dp(8), dp(2))
            // 整個 Terminal 共用同一張工作背景；子區域不再另畫卡片。
            setBackgroundColor(android.graphics.Color.rgb(20, 27, 36))
        }
        // 不建立頁內返回列；使用 Android 系統返回導覽，48dp 高度完整還給終端機。

        val views = TerminalWorkspaceViewFactory(this).create(
            onTerminalCommand = { command ->
                val sent = terminalCoordinator.sendCommand(command)
                if (!sent) terminalCoordinator.appendPythonOutput("\n[Shell] 尚未就緒，命令未送出。\n")
                sent
            },
            onClearOutput = terminalCoordinator::clearOutput,
            onReadLog = terminalCoordinator::currentLog,
            onClearLog = ::clearTerminalLog,
            onRunPython = {
                if (executionRunning) cancelPythonSource() else executeEditorSource()
            }
        )
        statusView = views.statusView
        outputView = views.outputView
        terminalCommandInput = views.terminalCommandInput
        sendTerminalCommandButton = views.sendTerminalCommandButton
        runPythonButton = views.runPythonButton
        root.addView(views.panel, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun updateRunPythonButton(runtimeStatus: String) {
        runPythonButton.isEnabled = latestEditorSource.isNotBlank() &&
            (runtimeStatus.contains("已連接") || executionRunning)
        runPythonButton.setImageResource(
            if (executionRunning) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            runPythonButton.tooltipText = getString(
                if (executionRunning) R.string.cancel_python else R.string.run_python
            )
        }
    }

    /** Terminal 的執行鍵重用 Editor 傳入的目前程式碼與 Application Runtime。 */
    private fun executeEditorSource() {
        val source = latestEditorSource
        if (source.isBlank() || executionRunning) return
        val workingDirectory = File(latestWorkingDirectory)
        if (!workingDirectory.isDirectory || !workingDirectory.canRead() || !workingDirectory.canWrite()) {
            terminalCoordinator.appendPythonOutput("\n[Python] 共用工作目錄不存在或無法讀寫，請返回 Editor 重新授權。\n")
            return
        }
        executionRunning = true
        updateRunPythonButton(terminalCoordinator.currentSnapshot().status)
        terminalCoordinator.setRuntimeStatus(getString(R.string.runtime_executing))
        val app = application as CpythonApplication
        app.runtimeExecutor.execute {
            val result = runCatching {
                app.ensureRuntime()
                app.executePython(source, workingDirectory.absolutePath)
            }
            mainHandler.post {
                if (destroyed) return@post
                executionRunning = false
                terminalCoordinator.setRuntimeStatus(getString(R.string.runtime_ready))
                result.onSuccess { execution ->
                    terminalCoordinator.appendPythonExecutionResult(execution, this)
                }.onFailure { failure ->
                    Log.e(TAG, "Python source execution from Terminal failed.", failure)
                    terminalCoordinator.appendPythonOutput(
                        "\n[Python 執行例外]\n${failure.stackTraceToString()}\n"
                    )
                }
                updateRunPythonButton(terminalCoordinator.currentSnapshot().status)
            }
        }
    }

    private fun cancelPythonSource() {
        val accepted = (application as CpythonApplication).cancelPythonExecution()
        if (accepted) {
            terminalCoordinator.setRuntimeStatus(getString(R.string.runtime_cancel_requested))
        } else {
            terminalCoordinator.appendPythonOutput("\n[Python] 目前沒有可取消的執行工作。\n")
        }
    }

    /** 讓 Runtime 狀態以顏色區分；不影響 Shell ready 與命令控制狀態。 */
    private fun renderRuntimeStatus(value: String) {
        statusView.text = value
        val color = when {
            value.contains("已連接") -> android.graphics.Color.rgb(115, 210, 160)
            value.contains("失敗") -> android.graphics.Color.rgb(242, 120, 120)
            value.contains("初始化") || value.contains("正在執行") ||
                value.contains("停止請求") -> android.graphics.Color.rgb(231, 196, 106)
            else -> android.graphics.Color.rgb(145, 161, 179)
        }
        statusView.setTextColor(color)
    }

    override fun onStop() {
        persistTerminalState()
        terminalSubscription?.close()
        terminalSubscription = null
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        persistTerminalState()
        outState.putBoolean(STATE_FILE_SAVED, true)
        super.onSaveInstanceState(outState)
    }

    /** 日誌清空立即保存獨立狀態，不影響 Terminal 畫面結果。 */
    private fun clearTerminalLog() {
        try {
            (application as CpythonApplication).clearDiagnosticsLog()
            terminalLogStateStore.save(source = "", output = "", status = "")
        } catch (failure: Exception) {
            (application as CpythonApplication).diagnosticsLogger.record(
                org.clarestelle.cpython.api.RuntimeDiagnosticLevel.ERROR,
                "terminal-state",
                "log.clear_failed",
                failure.message ?: failure.javaClass.name,
                failure
            )
            Log.e(TAG, "Unable to clear or persist Terminal log history.", failure)
        }
    }

    private fun persistTerminalState() {
        if (!::outputView.isInitialized || !::statusView.isInitialized) return
        val snapshot = terminalCoordinator.currentSnapshot()
        try {
            terminalStateStore.save(
                source = "",
                output = snapshot.output,
                status = snapshot.status
            )
        } catch (failure: Exception) {
            (application as CpythonApplication).diagnosticsLogger.record(
                org.clarestelle.cpython.api.RuntimeDiagnosticLevel.ERROR,
                "terminal-state",
                "output.persist_failed",
                failure.message ?: failure.javaClass.name,
                failure
            )
            Log.e(TAG, "Unable to persist Terminal output.", failure)
        }
        try {
            terminalLogStateStore.save(
                source = "",
                output = snapshot.log,
                status = ""
            )
        } catch (failure: Exception) {
            (application as CpythonApplication).diagnosticsLogger.record(
                org.clarestelle.cpython.api.RuntimeDiagnosticLevel.ERROR,
                "terminal-state",
                "log.persist_failed",
                failure.message ?: failure.javaClass.name,
                failure
            )
            Log.e(TAG, "Unable to persist Terminal log history.", failure)
        }
    }

    override fun onDestroy() {
        destroyed = true
        terminalSubscription?.close()
        terminalSubscription = null
        // 不關閉 Application-scoped PTY；切換頁面不應終止 Shell。
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_SOURCE = "org.clarestelle.cpython.extra.EDITOR_SOURCE"
        const val EXTRA_WORKING_DIRECTORY = "org.clarestelle.cpython.extra.WORKING_DIRECTORY"
        private const val TAG = "CPythonTerminalUI"
        const val TERMINAL_STATE_FILE = "terminal-state-v1.bin"
        const val TERMINAL_LOG_STATE_FILE = "terminal-log-state-v1.bin"
        const val STATE_FILE_SAVED = "terminal_state_file_saved"
    }
}
