package org.clarestelle.cpython

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.ImageButton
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
    private lateinit var sendTerminalCommandButton: ImageButton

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
            // 縮減頁面外圍空白，讓終端輸出取得更多垂直與水平空間。
            setPadding(dp(4), 0, dp(4), dp(2))
            // 整個 Terminal 共用同一張工作背景；子區域不再另畫卡片。
            setBackgroundColor(android.graphics.Color.rgb(20, 27, 36))
        }
        // Terminal 使用獨立原生 Toolbar；返回動作結束本頁，不重建或關閉 PTY。
        val toolbar = android.widget.Toolbar(this).apply {
            setBackgroundColor(android.graphics.Color.rgb(20, 27, 36))
            contentInsetStartWithNavigation = 0
            // 返回鍵與其他附加按鈕統一 16dp 圖示與 48dp 觸控區。
            addView(ImageButton(this@TerminalActivity).apply {
                setImageResource(android.R.drawable.ic_media_previous)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    android.graphics.Color.rgb(220, 230, 240)
                )
                contentDescription = "cpython.workspace.editor"
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setPadding(dp(16), dp(16), dp(16), dp(16))
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                val selectableBackground = android.util.TypedValue()
                if (theme.resolveAttribute(
                        android.R.attr.selectableItemBackgroundBorderless,
                        selectableBackground,
                        true
                    )
                ) setBackgroundResource(selectableBackground.resourceId)
                setOnClickListener { finish() }
            }, android.widget.Toolbar.LayoutParams(dp(48), dp(48), Gravity.START))
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(48)))

        statusView = TextView(this).apply {
            text = "正在啟動互動式 Shell…"
            contentDescription = "cpython.terminal.status"
            textSize = 13f
            setTextColor(android.graphics.Color.rgb(145, 161, 179))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
            background = null
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(1)
            bottomMargin = dp(1)
        })

        val views = TerminalWorkspaceViewFactory(this).create(
            onTerminalCommand = { command ->
                val sent = terminalCoordinator.sendCommand(command)
                if (!sent) statusView.text = "Shell 尚未就緒，命令未送出。"
                sent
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
