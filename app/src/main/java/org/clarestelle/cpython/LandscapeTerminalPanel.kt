package org.clarestelle.cpython

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ScrollView

/**
 * 橫屏內嵌 Terminal 的生命週期橋接器。
 * PTY 與輸出狀態仍由 Application-scoped Coordinator 擁有。
 */
internal class LandscapeTerminalPanel(
    private val activity: Activity,
    private val sourceProvider: () -> String,
    private val onRunPython: () -> Unit
) : AutoCloseable {
    private val app = activity.application as CpythonApplication
    private val coordinator = app.terminalSessionCoordinator
    private val mainHandler = Handler(Looper.getMainLooper())
    private var terminalSubscription: AutoCloseable? = null
    private var executionSubscription: AutoCloseable? = null
    private var executionActive = false
    private var lastRenderedOutput = ""
    private var closed = false

    val panel: android.widget.LinearLayout
    private val statusView: android.widget.TextView
    private val outputView: TerminalTextView
    private val sendButton: android.widget.ImageButton
    private val runButton: android.widget.ImageButton

    init {
        val views = TerminalWorkspaceViewFactory(activity).create(
            onTerminalCommand = { command ->
                val sent = coordinator.sendCommand(command)
                if (!sent) coordinator.appendPythonOutput("\n[Shell] 尚未就緒，命令未送出。\n")
                sent
            },
            onClearOutput = coordinator::clearOutput,
            onReadLog = coordinator::currentLog,
            onClearLog = app::clearDiagnosticsLog,
            onRunPython = onRunPython
        )
        panel = views.panel
        statusView = views.statusView
        outputView = views.outputView
        sendButton = views.sendTerminalCommandButton
        runButton = views.runPythonButton
    }

    fun start() {
        if (closed || terminalSubscription != null) return
        coordinator.start()
        terminalSubscription = coordinator.observe(::renderSnapshot)
        executionSubscription = app.observePythonExecution { active ->
            mainHandler.post {
                if (closed) return@post
                executionActive = active
                updateRunButton(coordinator.currentSnapshot())
            }
        }
    }

    fun stop() {
        terminalSubscription?.close()
        terminalSubscription = null
        executionSubscription?.close()
        executionSubscription = null
    }

    private fun renderSnapshot(snapshot: TerminalSessionSnapshot) {
        if (closed) return
        // 保留 TerminalTextView 的增量 ANSI/UTF-8 畫面處理。
        if (snapshot.output.startsWith(lastRenderedOutput)) {
            val appended = snapshot.output.substring(lastRenderedOutput.length)
            if (appended.isNotEmpty()) outputView.appendTerminalText(appended)
        } else {
            outputView.replaceTerminalText(snapshot.output)
        }
        lastRenderedOutput = snapshot.output
        statusView.text = snapshot.status
        statusView.setTextColor(
            when {
                snapshot.status.contains("失敗") -> Color.rgb(242, 120, 120)
                snapshot.status.contains("正在") || snapshot.status.contains("停止請求") ->
                    Color.rgb(231, 196, 106)
                else -> Color.rgb(115, 210, 160)
            }
        )
        sendButton.isEnabled = snapshot.ready
        updateRunButton(snapshot)
        outputView.highlightLastElapsedDuration()
        (outputView.parent as? ScrollView)?.post {
            (outputView.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN)
        }
    }

    fun refreshSourceAvailability() {
        updateRunButton(coordinator.currentSnapshot())
    }

    private fun updateRunButton(snapshot: TerminalSessionSnapshot) {
        val runtimeAvailable = snapshot.status.contains("已連接")
        runButton.isEnabled = sourceProvider().isNotBlank() && (runtimeAvailable || executionActive)
        runButton.setImageResource(
            if (executionActive) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            runButton.tooltipText = activity.getString(
                if (executionActive) R.string.cancel_python else R.string.run_python
            )
        }
    }

    override fun close() {
        closed = true
        stop()
    }
}
