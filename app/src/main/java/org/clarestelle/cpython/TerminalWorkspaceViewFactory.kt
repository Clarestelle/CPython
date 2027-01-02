package org.clarestelle.cpython

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.clarestelle.cpython.ui.CpythonDesignTokens as T
import org.clarestelle.cpython.ui.CpythonDesignTokens.dp

internal data class TerminalWorkspaceViews(
    val panel: LinearLayout,
    val statusView: TextView,
    val outputView: TerminalTextView,
    val terminalCommandInput: EditText,
    val sendTerminalCommandButton: ImageButton,
    val runPythonButton: ImageButton
)

/**
 * 基於原版 TerminalWorkspaceViewFactory.kt 進行直接升級：
 * 1. 移除原版未使用的重複 historyUpButton / historyDownButton 變數。
 * 2. 將歷史 ↑/↓ 移到拇指易達的底部 $ 命令列旁，頂列專注顯示長狀態文字 + 日誌/清空/執行。
 * 3. 完整承襲原版終端深岩 #141B24、輸出 #DCE6F0 與翠綠提示 #73D2A0。
 */
internal class TerminalWorkspaceViewFactory(private val activity: Activity) {

    fun create(
        onTerminalCommand: (String) -> Boolean,
        onClearOutput: (() -> Unit)? = null,
        onReadLog: () -> String,
        onClearLog: () -> Unit,
        onRunPython: () -> Unit
    ): TerminalWorkspaceViews {
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(T.TerminalCanvas)
            setPadding(activity.dp(8), activity.dp(4), activity.dp(8), activity.dp(6))
        }

        lateinit var outputView: TerminalTextView

        // 第一列：終端標題與執行入口
        val runPythonButton = ImageButton(activity).apply {
            setImageResource(android.R.drawable.ic_media_play)
            setColorFilter(T.TerminalPrompt)
            contentDescription = "cpython.terminal.run"
            isEnabled = false
            background = T.rippleSurface(Color.TRANSPARENT, T.TerminalBorder, activity.dp(T.RADIUS_CONTROL_DP))
            setPadding(activity.dp(2), activity.dp(2), activity.dp(2), activity.dp(2))
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setOnClickListener { onRunPython() }
        }
        val topRunRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                text = "終端機"
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(T.TerminalOutput)
                setPadding(activity.dp(6), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, activity.dp(40), 1f))
            addView(runPythonButton, LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)))
        }
        panel.addView(topRunRow, LinearLayout.LayoutParams(-1, activity.dp(44)))

        // 第二列：狀態文字、日誌與清空按鈕
        val statusView = TextView(activity).apply {
            text = "正在初始化 Python…"
            contentDescription = "cpython.terminal.status"
            textSize = 12f
            setTextColor(T.TerminalPrompt)
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(6), 0, activity.dp(8), 0)
        }
        val statusToolsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.terminal.toolbar.status-tools"
            addView(statusView, LinearLayout.LayoutParams(0, activity.dp(36), 1f))
            addView(iconButton(android.R.drawable.ic_menu_recent_history, "cpython.terminal.log") {
                showLogDialog(outputView, onReadLog, onClearLog)
            }, LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)))
            addView(iconButton(android.R.drawable.ic_menu_delete, "cpython.terminal.clear") {
                if (onClearOutput != null) onClearOutput.invoke() else outputView.clearTerminal()
            }, LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)).apply {
                marginStart = activity.dp(2)
            })
        }
        panel.addView(statusToolsRow, LinearLayout.LayoutParams(-1, activity.dp(38)))

        // 主終端輸出區
        outputView = TerminalTextView(activity).apply {
            contentDescription = "cpython.terminal.output"
            isSaveEnabled = false
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setLineSpacing(activity.dp(2).toFloat(), 1.15f)
            text = ""
            hint = activity.getString(R.string.output_placeholder)
            setHintTextColor(T.TerminalMuted)
            setTextColor(T.TerminalOutput)
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
            setTextIsSelectable(true)
            background = null
        }
        val outputScroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            background = T.roundedSurface(T.TerminalSurface, T.TerminalBorder, activity.dp(12), 1)
            addView(outputView, ViewGroup.LayoutParams(-1, -2))
        }
        panel.addView(outputScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = activity.dp(6)
            bottomMargin = activity.dp(8)
        })

        // 底部命令列：歷史按鈕只有單一實例
        val commandHistory = TerminalCommandHistory()
        val input = EditText(activity).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND
            contentDescription = "cpython.terminal.command"
            hint = "輸入 Shell 命令"
            setHintTextColor(T.TerminalMuted)
            typeface = Typeface.MONOSPACE
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setPadding(activity.dp(6), activity.dp(8), activity.dp(6), activity.dp(8))
            background = null
        }
        fun submit() {
            val command = input.text.toString()
            if (command.isBlank()) return
            if (onTerminalCommand(command)) {
                commandHistory.record(command)
                input.text.clear()
            }
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submit()
                true
            } else false
        }
        val sendBtn = ImageButton(activity).apply {
            setImageResource(android.R.drawable.ic_menu_send)
            setColorFilter(T.TerminalCanvas)
            contentDescription = "cpython.terminal.send"
            background = T.rippleSurface(T.TerminalPrompt, T.TerminalOutput, activity.dp(8))
            setPadding(activity.dp(2), activity.dp(2), activity.dp(2), activity.dp(2))
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setOnClickListener { submit() }
        }
        val commandRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = T.roundedSurface(T.TerminalSurface, T.TerminalBorder, activity.dp(12), 1)
            setPadding(activity.dp(4), activity.dp(4), activity.dp(6), activity.dp(4))
            addView(iconButton(android.R.drawable.arrow_up_float, "cpython.terminal.history-up") {
                commandHistory.previous(input.text.toString())?.let { previous ->
                    input.setText(previous)
                    input.setSelection(previous.length)
                }
            }, LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)))
            addView(iconButton(android.R.drawable.arrow_down_float, "cpython.terminal.history-down") {
                val next = commandHistory.next().orEmpty()
                input.setText(next)
                input.setSelection(next.length)
            }, LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)))
            addView(TextView(activity).apply {
                text = "$"
                typeface = Typeface.MONOSPACE
                textSize = 17f
                setTextColor(T.TerminalPrompt)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(activity.dp(24), activity.dp(38)))
            addView(input, LinearLayout.LayoutParams(0, activity.dp(42), 1f))
            addView(sendBtn, LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)))
        }
        panel.addView(commandRow, LinearLayout.LayoutParams(-1, -2))

        return TerminalWorkspaceViews(
            panel = panel,
            statusView = statusView,
            outputView = outputView,
            terminalCommandInput = input,
            sendTerminalCommandButton = sendBtn,
            runPythonButton = runPythonButton
        )
    }

    private fun iconButton(resId: Int, desc: String, action: () -> Unit) =
        ImageButton(activity).apply {
            setImageResource(resId)
            setColorFilter(T.TerminalMuted)
            contentDescription = desc
            background = T.rippleSurface(Color.TRANSPARENT, T.TerminalBorder, activity.dp(8))
            setPadding(activity.dp(2), activity.dp(2), activity.dp(2), activity.dp(2))
            minimumWidth = activity.dp(24)
            minimumHeight = activity.dp(24)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setOnClickListener { action() }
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
            setTextColor(Color.rgb(32, 33, 36))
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
                    "ERROR" -> Color.rgb(179, 38, 30)
                    "WARN" -> Color.rgb(138, 90, 0)
                    "DEBUG" -> Color.rgb(82, 100, 119)
                    else -> Color.rgb(24, 121, 78)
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
                    ForegroundColorSpan(Color.rgb(24, 28, 35)),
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
                    ForegroundColorSpan(Color.rgb(24, 28, 35)),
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
                    ForegroundColorSpan(Color.rgb(60, 64, 67)),
                    continuationStart,
                    formatted.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return formatted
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
        val OUTPUT_TEXT_COLOR = T.TerminalOutput
        val MUTED_TEXT_COLOR = T.TerminalMuted
        val PROMPT_COLOR = T.TerminalPrompt
    }
}
