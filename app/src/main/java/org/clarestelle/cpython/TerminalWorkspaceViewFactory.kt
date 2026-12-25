package org.clarestelle.cpython

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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

/** Terminal UI contract; it exposes neither editor state nor code-editing controls. */
internal data class TerminalWorkspaceViews(
    val panel: LinearLayout,
    val outputView: TerminalTextView,
    val terminalCommandInput: EditText,
    val sendTerminalCommandButton: Button
)

/** Full-screen terminal workspace with a persistent output viewport and a dedicated command row. */
internal class TerminalWorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onTerminalCommand: (String) -> Boolean,
        onClearOutput: (() -> Unit)? = null
    ): TerminalWorkspaceViews {
        val outputView = TerminalTextView(activity).apply {
            contentDescription = "cpython.terminal.output"
            isSaveEnabled = false
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = ""
            hint = activity.getString(R.string.output_placeholder)
            setTextColor(OUTPUT_TEXT_COLOR)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextIsSelectable(true)
            setBackgroundColor(OUTPUT_BACKGROUND)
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
            background = roundedSurface(INPUT_BACKGROUND, INPUT_BORDER, dp(10))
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
        val historyUpButton = Button(activity).apply {
            text = "↑"
            contentDescription = "cpython.terminal.history-up"
            isAllCaps = false
            minWidth = dp(44)
            minHeight = dp(48)
            setOnClickListener {
                commandHistory.previous(terminalCommandInput.text.toString())?.let(::setCommandInput)
            }
        }
        val historyDownButton = Button(activity).apply {
            text = "↓"
            contentDescription = "cpython.terminal.history-down"
            isAllCaps = false
            minWidth = dp(44)
            minHeight = dp(48)
            setOnClickListener {
                commandHistory.next()?.let(::setCommandInput)
            }
        }

        val sendTerminalCommandButton = Button(activity).apply {
            text = "執行"
            contentDescription = "cpython.terminal.send"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { submitCurrentCommand() }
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
            setPadding(0, dp(8), 0, 0)
            addView(TextView(activity).apply {
                text = "$"
                typeface = Typeface.MONOSPACE
                textSize = 18f
                setTextColor(PROMPT_COLOR)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(28), dp(48)))
            addView(historyUpButton, LinearLayout.LayoutParams(dp(44), -2).apply { marginEnd = dp(4) })
            addView(terminalCommandInput, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(4) })
            addView(historyDownButton, LinearLayout.LayoutParams(dp(44), -2).apply { marginEnd = dp(4) })
            addView(sendTerminalCommandButton, LinearLayout.LayoutParams(
                dp(76), LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                text = "SESSION OUTPUT"
                typeface = Typeface.MONOSPACE
                textSize = 11f
                setTextColor(MUTED_TEXT_COLOR)
                letterSpacing = 0.08f
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(activity).apply {
                text = "複製"
                contentDescription = "cpython.terminal.copy"
                isAllCaps = false
                minHeight = dp(40)
                setOnClickListener {
                    val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Terminal output", outputView.text))
                }
            }, LinearLayout.LayoutParams(dp(72), -2))
            addView(Button(activity).apply {
                text = "清空"
                contentDescription = "cpython.terminal.clear"
                isAllCaps = false
                minHeight = dp(40)
                setOnClickListener {
                    if (onClearOutput != null) onClearOutput.invoke()
                    else outputView.clearTerminal()
                }
            }, LinearLayout.LayoutParams(dp(72), -2).apply { marginStart = dp(6) })
        }

        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
            setBackgroundColor(PANEL_BACKGROUND)
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(outputScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply {
                topMargin = dp(4)
            })
            addView(commandRow, LinearLayout.LayoutParams(-1, -2))
        }

        return TerminalWorkspaceViews(
            panel = panel,
            outputView = outputView,
            terminalCommandInput = terminalCommandInput,
            sendTerminalCommandButton = sendTerminalCommandButton
        )
    }

    private fun roundedSurface(fillColor: Int, strokeColor: Int, radius: Int) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radius.toFloat()
            setStroke(dp(1), strokeColor)
        }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private companion object {
        val PANEL_BACKGROUND = Color.rgb(20, 27, 36)
        val OUTPUT_BACKGROUND = Color.rgb(13, 19, 27)
        val INPUT_BACKGROUND = Color.rgb(29, 39, 51)
        val INPUT_BORDER = Color.rgb(55, 70, 88)
        val OUTPUT_TEXT_COLOR = Color.rgb(220, 230, 240)
        val MUTED_TEXT_COLOR = Color.rgb(145, 161, 179)
        val PROMPT_COLOR = Color.rgb(115, 210, 160)
    }
}
