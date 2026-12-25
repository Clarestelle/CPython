package org.clarestelle.cpython

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** 獨立 Terminal 頁面；PTY 由 Application 持有，Activity 僅訂閱 UI。 */
class TerminalActivity : Activity() {
    private val terminalCoordinator by lazy {
        (application as CpythonApplication).terminalSessionCoordinator
    }
    private val terminalStateStore by lazy {
        ActivityStateStore(filesDir, TERMINAL_STATE_FILE)
    }
    private var destroyed = false
    private var terminalSubscription: AutoCloseable? = null
    private var lastRenderedOutput = ""
    private lateinit var statusView: TextView
    private lateinit var outputView: TerminalTextView
    private lateinit var terminalCommandInput: android.widget.EditText
    private lateinit var sendTerminalCommandButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildContent()
        if (savedInstanceState?.getBoolean(STATE_FILE_SAVED, false) == true) {
            runCatching { terminalStateStore.restore() }
                .onSuccess { snapshot ->
                    if (snapshot != null) {
                        terminalCoordinator.restoreOutput(snapshot.output, snapshot.status)
                    }
                }
                .onFailure { failure ->
                    Log.e(TAG, "Unable to restore Terminal history.", failure)
                    runCatching { terminalStateStore.clear() }
                }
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
            statusView.text = snapshot.status
            sendTerminalCommandButton.isEnabled = snapshot.ready
            val parent = outputView.parent as? android.widget.ScrollView
            parent?.post { parent.fullScroll(android.view.View.FOCUS_DOWN) }
        }
        terminalCoordinator.start()
    }

    private fun buildContent() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
            setBackgroundColor(android.graphics.Color.rgb(247, 244, 239))
        }
        // Terminal 使用獨立原生 Toolbar；返回動作結束本頁，不重建或關閉 PTY。
        val toolbar = android.widget.Toolbar(this).apply {
            title = "終端機"
            subtitle = "互動式 Android Shell · PTY"
            setTitleTextColor(android.graphics.Color.rgb(55, 47, 58))
            setSubtitleTextColor(android.graphics.Color.rgb(132, 121, 132))
            setBackgroundColor(android.graphics.Color.rgb(247, 244, 239))
            contentInsetStartWithNavigation = 0
            addView(Button(this@TerminalActivity).apply {
                text = "編輯器"
                contentDescription = "cpython.workspace.editor"
                isAllCaps = false
                minHeight = dp(44)
                setOnClickListener { finish() }
            }, android.widget.Toolbar.LayoutParams(dp(104), -2, Gravity.END))
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))

        statusView = TextView(this).apply {
            text = "正在啟動互動式 Shell…"
            contentDescription = "cpython.terminal.status"
            textSize = 13f
            setTextColor(android.graphics.Color.rgb(72, 99, 79))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.rgb(239, 243, 237))
                cornerRadius = dp(12).toFloat()
            }
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6)
            bottomMargin = dp(8)
        })

        val views = TerminalWorkspaceViewFactory(this).create(
            onTerminalCommand = { command ->
                if (terminalCoordinator.sendCommand(command)) {
                    terminalCommandInput.text.clear()
                } else {
                    statusView.text = "Shell 尚未就緒，命令未送出。"
                }
            },
            onClearOutput = terminalCoordinator::clearOutput
        )
        outputView = views.outputView
        terminalCommandInput = views.terminalCommandInput
        sendTerminalCommandButton = views.sendTerminalCommandButton
        root.addView(views.panel, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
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
            Log.e(TAG, "Unable to persist Terminal history.", failure)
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

    private companion object {
        const val TAG = "CPythonTerminalUI"
        const val TERMINAL_STATE_FILE = "terminal-state-v1.bin"
        const val STATE_FILE_SAVED = "terminal_state_file_saved"
    }
}
