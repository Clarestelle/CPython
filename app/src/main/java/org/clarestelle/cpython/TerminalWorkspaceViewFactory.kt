package org.clarestelle.cpython

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** 終端機工作區的 UI 契約；不暴露編輯器狀態或 Python 編輯控制。 */
internal data class TerminalWorkspaceViews(
    val panel: LinearLayout,
    val statusView: TextView,
    val outputView: TerminalTextView,
    val terminalCommandInput: EditText,
    val sendTerminalCommandButton: Button
)

/** 終端機專屬 UI 建立器；PTY/session 仍由既有 TerminalSessionController 管理。 */
internal class TerminalWorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onTerminalCommand: (String) -> Unit,
        onClearOutput: (() -> Unit)? = null,
        showStatusView: Boolean = true
    ): TerminalWorkspaceViews {
        val statusView = TextView(activity).apply {
            contentDescription = "cpython.terminal.status"
            text = "正在啟動互動式 Shell…"
            textSize = 12f
            setTextColor(MUTED_COLOR)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = roundedSurface(Color.rgb(239, 243, 237), PANEL_BORDER_COLOR, dp(10))
        }
        val outputView = TerminalTextView(activity).apply {
            // 給終端輸出唯一識別，避免 UI 測試誤抓標題或狀態文字。
            contentDescription = "cpython.terminal.output"
            // 輸出區保留等寬字型、文字選取及原生複製行為。
            isSaveEnabled = false
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = ""
            hint = activity.getString(R.string.output_placeholder)
            setTextColor(INK_COLOR)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
        }
        val outputScroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            background = roundedSurface(OUTPUT_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(10))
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
            hint = "輸入 Shell 命令（↑↓ 歷史）"
            textSize = 14f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedSurface(INPUT_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(10))
        }
        val commandHistory = TerminalCommandHistory()
        fun setCommandInput(value: String) {
            terminalCommandInput.setText(value)
            terminalCommandInput.setSelection(terminalCommandInput.text.length)
            terminalCommandInput.requestFocus()
        }
        val historyUpButton = Button(activity).apply {
            text = "↑"
            contentDescription = "cpython.terminal.history-up"
            isAllCaps = false
            minWidth = dp(36)
            minHeight = dp(44)
            isEnabled = false
        }
        val historyDownButton = Button(activity).apply {
            text = "↓"
            contentDescription = "cpython.terminal.history-down"
            isAllCaps = false
            minWidth = dp(36)
            minHeight = dp(44)
            isEnabled = false
        }
        historyUpButton.setOnClickListener {
            commandHistory.previous(terminalCommandInput.text.toString())?.let(::setCommandInput)
            historyUpButton.isEnabled = commandHistory.canNavigatePrevious
            historyDownButton.isEnabled = commandHistory.canNavigateNext
        }
        historyDownButton.setOnClickListener {
            commandHistory.next()?.let(::setCommandInput)
            historyDownButton.isEnabled = commandHistory.canNavigateNext
            historyUpButton.isEnabled = commandHistory.canNavigatePrevious
        }
        fun submitCurrentCommand() {
            val command = terminalCommandInput.text.toString()
            if (command.isBlank()) return
            onTerminalCommand(command)
            commandHistory.record(command)
            historyUpButton.isEnabled = commandHistory.canNavigatePrevious
            historyDownButton.isEnabled = commandHistory.canNavigateNext
        }
        val sendTerminalCommandButton = Button(activity).apply {
            text = "送出"
            contentDescription = "cpython.terminal.send"
            isAllCaps = false
            minHeight = dp(48)
            isEnabled = false
            setOnClickListener { submitCurrentCommand() }
        }
        terminalCommandInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                submitCurrentCommand()
                true
            } else false
        }

        val terminalCommandRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(historyUpButton, LinearLayout.LayoutParams(
                dp(36), LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(4) })
            addView(terminalCommandInput, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(4) })
            addView(historyDownButton, LinearLayout.LayoutParams(
                dp(36), LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(4) })
            addView(sendTerminalCommandButton, LinearLayout.LayoutParams(
                dp(68), LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        val panel = createPanel()
        val terminalHeadingRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionHeading("終端機", "互動式 Android Shell · PTY"),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(activity).apply {
                text = "複製"
                contentDescription = "cpython.terminal.copy"
                isAllCaps = false
                minHeight = dp(40)
                setOnClickListener {
                    val value = outputView.text?.toString().orEmpty()
                    if (value.isBlank()) {
                        Toast.makeText(activity, "目前沒有終端輸出可複製。", Toast.LENGTH_SHORT).show()
                    } else {
                        val clipboard = activity.getSystemService(Activity.CLIPBOARD_SERVICE) as? ClipboardManager
                        if (clipboard == null) {
                            Toast.makeText(activity, "無法存取系統剪貼簿。", Toast.LENGTH_SHORT).show()
                        } else {
                            clipboard.setPrimaryClip(ClipData.newPlainText("CPython Terminal", value))
                            Toast.makeText(activity, "已複製終端輸出。", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }, LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(Button(activity).apply {
                text = "清空"
                contentDescription = "cpython.terminal.clear"
                isAllCaps = false
                minHeight = dp(40)
                setOnClickListener {
                    if (onClearOutput != null) onClearOutput.invoke()
                    else outputView.clearTerminal()
                }
            }, LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        panel.addView(terminalHeadingRow, wrapContent())
        if (showStatusView) {
            panel.addView(statusView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) })
        }
        panel.addView(outputScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(8) })
        panel.addView(terminalCommandRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        return TerminalWorkspaceViews(
            panel = panel,
            statusView = statusView,
            outputView = outputView,
            terminalCommandInput = terminalCommandInput,
            sendTerminalCommandButton = sendTerminalCommandButton
        )
    }

    private fun createPanel() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(12))
        background = roundedSurface(PANEL_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(16))
    }

    private fun sectionHeading(title: String, description: String) =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(activity).apply {
                text = title
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(INK_COLOR)
            }, wrapContent())
            addView(TextView(activity).apply {
                text = description
                textSize = 12f
                setTextColor(MUTED_COLOR)
                setPadding(0, dp(3), 0, 0)
            }, wrapContent())
        }

    private fun roundedSurface(fillColor: Int, strokeColor: Int, radius: Int) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radius.toFloat()
            setStroke(dp(1), strokeColor)
        }

    private fun wrapContent() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private companion object {
        val PANEL_SURFACE_COLOR = Color.rgb(255, 253, 250)
        val INPUT_SURFACE_COLOR = Color.rgb(255, 255, 255)
        val OUTPUT_SURFACE_COLOR = Color.rgb(250, 248, 245)
        val PANEL_BORDER_COLOR = Color.rgb(230, 224, 217)
        val INK_COLOR = Color.rgb(55, 47, 58)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
    }
}
