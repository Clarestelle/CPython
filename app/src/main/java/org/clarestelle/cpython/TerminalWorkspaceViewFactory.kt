package org.clarestelle.cpython

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.FrameLayout
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.EditText
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Terminal UI contract; it exposes neither editor state nor code-editing controls. */
internal data class TerminalWorkspaceViews(
    val panel: LinearLayout,
    val statusView: TextView,
    val outputView: TerminalTextView,
    val terminalCommandInput: EditText,
    val sendTerminalCommandButton: ImageButton,
    val runPythonButton: ImageButton
)

/** Full-screen terminal workspace with a persistent output viewport and a dedicated command row. */
internal class TerminalWorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onTerminalCommand: (String) -> Boolean,
        onClearOutput: (() -> Unit)? = null,
        onReadLog: () -> String,
        onClearLog: () -> Unit,
        onRunPython: () -> Unit
    ): TerminalWorkspaceViews {
        val outputView = TerminalTextView(activity).apply {
            contentDescription = "cpython.terminal.output"
            isSaveEnabled = false
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = ""
            hint = activity.getString(R.string.output_placeholder)
            setTextColor(OUTPUT_TEXT_COLOR)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setTextIsSelectable(true)
            background = null
        }
        val outputScroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            clipToPadding = false
            setBackgroundColor(OUTPUT_BACKGROUND)
            addView(outputView, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        val terminalCommandInput = EditText(activity).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            contentDescription = "cpython.terminal.command"
            hint = "輸入 Shell 命令"
            setHintTextColor(MUTED_TEXT_COLOR)
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = null
        }
        val commandHistory = TerminalCommandHistory()
        fun setCommandInput(value: String) {
            terminalCommandInput.setText(value)
            terminalCommandInput.setSelection(value.length)
        }
        fun submitCurrentCommand() {
            val command = terminalCommandInput.text.toString()
            if (command.isBlank()) return
            if (onTerminalCommand(command)) {
                commandHistory.record(command)
                terminalCommandInput.text.clear()
            }
        }
        val historyUpButton = iconButton(
            android.R.drawable.ic_media_previous,
            "cpython.terminal.history-up"
        ) {
            commandHistory.previous(terminalCommandInput.text.toString())?.let(::setCommandInput)
        }
        val historyDownButton = iconButton(
            android.R.drawable.ic_media_next,
            "cpython.terminal.history-down"
        ) {
            commandHistory.next()?.let(::setCommandInput)
        }

        val sendTerminalCommandButton = iconButton(
            android.R.drawable.ic_menu_send,
            "cpython.terminal.send",
            tint = PROMPT_COLOR,
            action = ::submitCurrentCommand
        ).apply {
            // Shell 送出是終端機主操作，圖示略大於其他附加操作。
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        terminalCommandInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                submitCurrentCommand()
                true
            } else false
        }

        val commandRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
            addView(TextView(activity).apply {
                text = "$"
                typeface = Typeface.MONOSPACE
                textSize = 18f
                setTextColor(PROMPT_COLOR)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(28), dp(48)))
            addView(terminalCommandInput, LinearLayout.LayoutParams(
                0, dp(48), 1f
            ).apply { marginEnd = dp(4) })
            addView(sendTerminalCommandButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        }

        // Python Runtime 狀態與 Terminal 工具位於執行入口下方。
        val statusView = TextView(activity).apply {
            text = "正在初始化 Python…"
            contentDescription = "cpython.terminal.status"
            textSize = 13f
            setTextColor(MUTED_TEXT_COLOR)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
            background = null
        }
        // Terminal 執行入口與 Editor 共用右上角位置：外槽 40dp、按鈕本體 24dp。
        val runPythonButton = iconButton(
            android.R.drawable.ic_media_play,
            "cpython.terminal.run",
            tint = PROMPT_COLOR,
            action = onRunPython,
            buttonSize = 24,
            contentPadding = 2,
            showFeedback = false
        ).apply {
            isEnabled = false
        }
        val runActionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(FrameLayout(activity).apply {
                addView(runPythonButton, FrameLayout.LayoutParams(
                    dp(24), dp(24), Gravity.CENTER
                ))
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
        }

        // Python 狀態與 Terminal 工具整列下移，為右上角執行入口保留獨立列。
        val statusToolsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.terminal.toolbar.status-tools"
            addView(statusView, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(iconButton(
                android.R.drawable.ic_media_previous,
                "cpython.terminal.history-up"
            ) {
                commandHistory.previous(terminalCommandInput.text.toString())?.let(::setCommandInput)
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(iconButton(
                android.R.drawable.ic_media_next,
                "cpython.terminal.history-down"
            ) {
                commandHistory.next()?.let(::setCommandInput)
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            // 分享入口改為日誌；清空與複製集中在日誌對話框底部。
            addView(iconButton(
                android.R.drawable.ic_menu_recent_history,
                "cpython.terminal.log"
            ) {
                showLogDialog(outputView, onReadLog, onClearLog)
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            // 保留獨立的清空輸出入口；不必先打開日誌對話框。
            addView(iconButton(
                android.R.drawable.ic_menu_delete,
                "cpython.terminal.clear"
            ) {
                if (onClearOutput != null) onClearOutput.invoke()
                else outputView.clearTerminal()
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            contentDescription = "cpython.terminal.toolbar"
            addView(runActionRow, LinearLayout.LayoutParams(-1, dp(40)))
            addView(statusToolsRow, LinearLayout.LayoutParams(-1, dp(48)))
        }
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // 外層 Activity 已提供 8dp 邊界；此處不再加內距，讓 Run 座標與 Editor 完全一致。
            setPadding(0, 0, 0, dp(4))
            // 終端機工作區透明，背景由 Activity 根視圖統一提供。
            background = null
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(outputScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply {
                topMargin = dp(2)
            })
            addView(commandRow, LinearLayout.LayoutParams(-1, -2))
        }

        return TerminalWorkspaceViews(
            panel = panel,
            statusView = statusView,
            outputView = outputView,
            terminalCommandInput = terminalCommandInput,
            sendTerminalCommandButton = sendTerminalCommandButton,
            runPythonButton = runPythonButton
        )
    }

    /** 日誌視窗顯示獨立日誌記錄；不讀寫 Terminal 輸出清空狀態。 */
    private fun showLogDialog(
        outputView: TerminalTextView,
        onReadLog: () -> String,
        onClearLog: () -> Unit
    ) {
        val logContent = TextView(activity).apply {
            contentDescription = "cpython.terminal.log.content"
            typeface = Typeface.MONOSPACE
            textSize = 13f
            // 診斷訊息必須保持完全不透明，避免繼承主題或父容器的淡化效果。
            alpha = 1f
            setTextColor(Color.rgb(248, 250, 253))
            setBackgroundColor(LOG_BACKGROUND)
            setHintTextColor(MUTED_TEXT_COLOR)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
            hint = "目前沒有診斷日誌"
            text = formatDiagnosticLog(onReadLog())
        }
        val logScroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            setBackgroundColor(LOG_BACKGROUND)
            addView(logContent, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        // 操作文字直接顯示在日誌對話框底色上，不繪製獨立按鈕底框。
        fun createActionButton(label: String, description: String) = Button(activity).apply {
            text = label
            contentDescription = description
            isAllCaps = false
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setPadding(dp(18), 0, dp(18), 0)
            minWidth = dp(88)
            minHeight = dp(48)
            background = null
            backgroundTintList = null
        }

        val clearButton = createActionButton("清空", "cpython.terminal.log.clear")
        val copyButton = createActionButton("複製", "cpython.terminal.log.copy")
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(clearButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)
            ))
            addView(android.widget.Space(activity), LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(copyButton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)
            ))
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
            addView(logScroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(320)
            ))
            addView(actions, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)
            ))
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("日誌")
            .setView(content)
            .create()

        // Terminal 輸出更新時同步讀取獨立日誌；使用者已往上翻閱時不強制拉回底部。
        val outputWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val followOutput = logScroll.height == 0 ||
                    logScroll.scrollY + logScroll.height >= logContent.height - dp(24)
                logContent.text = formatDiagnosticLog(onReadLog())
                if (followOutput) {
                    logScroll.post { logScroll.fullScroll(android.view.View.FOCUS_DOWN) }
                }
            }

            override fun afterTextChanged(s: android.text.Editable?) = Unit
        }

        clearButton.setOnClickListener {
            // 只清除獨立日誌；Terminal 輸出視圖與歷史完全不動。
            onClearLog()
            logContent.text = formatDiagnosticLog(onReadLog())
        }
        copyButton.setOnClickListener {
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText("Terminal log", onReadLog())
            )
            dialog.dismiss()
        }
        dialog.setOnDismissListener {
            outputView.removeTextChangedListener(outputWatcher)
        }
        outputView.addTextChangedListener(outputWatcher)
        dialog.show()
        logScroll.post { logScroll.fullScroll(android.view.View.FOCUS_DOWN) }
    }

    /** Format only the view; the clipboard continues to receive the complete raw diagnostic log. */
    private fun formatDiagnosticLog(raw: String): CharSequence {
        val formatted = SpannableStringBuilder()
        val eventPattern = Regex(
            """^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z) \[(DEBUG|INFO|WARN|ERROR)] ([^ ]+) - (.*)$"""
        )
        raw.lineSequence().forEach { line ->
            val match = eventPattern.matchEntire(line)
            if (match != null) {
                if (formatted.isNotEmpty()) formatted.append('\n')
                val timestampStart = formatted.length
                formatted.append(match.groupValues[1])
                formatted.setSpan(
                    ForegroundColorSpan(MUTED_TEXT_COLOR),
                    timestampStart,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                formatted.append("  ")
                val level = match.groupValues[2]
                val levelStart = formatted.length
                formatted.append("[").append(level).append("]")
                val levelColor = when (level) {
                    "ERROR" -> Color.rgb(255, 105, 105)
                    "WARN" -> Color.rgb(255, 211, 92)
                    "DEBUG" -> Color.rgb(198, 210, 224)
                    else -> Color.rgb(105, 235, 160)
                }
                formatted.setSpan(
                    ForegroundColorSpan(levelColor),
                    levelStart,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                formatted.append("  ")
                val eventStart = formatted.length
                formatted.append(match.groupValues[3])
                formatted.setSpan(
                    ForegroundColorSpan(Color.rgb(248, 250, 253)),
                    eventStart,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                formatted.setSpan(
                    StyleSpan(Typeface.BOLD),
                    eventStart,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                formatted.append("  ")
                val messageStart = formatted.length
                formatted.append(match.groupValues[4])
                formatted.setSpan(
                    ForegroundColorSpan(Color.rgb(248, 250, 253)),
                    messageStart,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                formatted.append('\n')
            } else if (line.isNotBlank()) {
                // Stacktrace 與續行保留完整內容，使用不透明高對比文字。
                val continuationStart = formatted.length
                formatted.append("    ").append(line).append('\n')
                formatted.setSpan(
                    ForegroundColorSpan(Color.rgb(235, 241, 249)),
                    continuationStart,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return formatted
    }

    private fun iconButton(
        icon: Int,
        description: String,
        tint: Int = MUTED_TEXT_COLOR,
        buttonSize: Int = 48,
        contentPadding: Int = 16,
        showFeedback: Boolean = true,
        action: () -> Unit
    ) = ImageButton(activity).apply {
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(tint)
        contentDescription = description
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            tooltipText = description.substringAfterLast('.').replace('-', ' ')
        }
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        setPadding(dp(contentPadding), dp(contentPadding), dp(contentPadding), dp(contentPadding))
        minimumWidth = dp(buttonSize)
        minimumHeight = dp(buttonSize)
        if (showFeedback) {
            val selectableBackground = android.util.TypedValue()
            if (activity.theme.resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless,
                    selectableBackground,
                    true
                )
            ) {
                setBackgroundResource(selectableBackground.resourceId)
            }
        } else {
            background = null
        }
        setOnClickListener { action() }
    }

    private fun roundedSurface(fillColor: Int, radius: Int) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radius.toFloat()
        }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private companion object {
        val PANEL_BACKGROUND = Color.TRANSPARENT
        val OUTPUT_BACKGROUND = Color.TRANSPARENT
        val INPUT_BACKGROUND = Color.TRANSPARENT
        val OUTPUT_TEXT_COLOR = Color.rgb(220, 230, 240)
        val LOG_BACKGROUND = Color.rgb(22, 27, 34)
        val MUTED_TEXT_COLOR = Color.rgb(145, 161, 179)
        val PROMPT_COLOR = Color.rgb(115, 210, 160)
    }
}
