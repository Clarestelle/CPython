package org.clarestelle.cpython

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toolbar
import android.text.Editable
import android.text.TextWatcher
import android.text.Spannable
import android.text.style.ForegroundColorSpan

/** Activity 與畫面分離：此類別只負責建立原生 Android 工作區元件。 */
internal data class WorkspaceViews(
    val root: View,
    val statusView: TextView,
    val sourceEditor: EditText,
    val runButton: Button,
    val installWheelButton: Button,
    val outputView: TerminalTextView,
    val terminalCommandInput: EditText,
    val sendTerminalCommandButton: Button
)

/** 使用 Android SDK 原生元件建立分層清楚的手機與大螢幕工作區。 */
internal class WorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit,
        onTerminalCommand: (String) -> Unit,
        onSaveFileClick: () -> Unit = {},
        onOpenFileClick: () -> Unit = {},
        onInstallPackage: (String) -> Unit = {}
    ): WorkspaceViews {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND_COLOR)
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }

        // 保留原生 Toolbar，讓產品識別與版本資訊集中在頁面頂端。
        val toolbar = Toolbar(activity).apply {
            title = activity.getString(R.string.app_name)
            subtitle = "Python 開發工作台 · Official CPython 3.15.3"
            setTitleTextColor(INK_COLOR)
            setSubtitleTextColor(MUTED_COLOR)
            setBackgroundColor(BACKGROUND_COLOR)
            contentInsetStartWithNavigation = 0
        }
        root.addView(toolbar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(56)
        ))

        // 狀態獨立成一條輕量資訊列，不再與工作區內容混在一起。
        val statusView = TextView(activity).apply {
            text = activity.getString(R.string.runtime_initializing)
            textSize = 13f
            setTextColor(STATUS_COLOR)
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedSurface(STATUS_SURFACE_COLOR, STATUS_BORDER_COLOR, dp(12))
        }
        root.addView(statusView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(12)
        })

        val wideLayout = activity.resources.configuration.screenWidthDp >= 600
        val workspace = LinearLayout(activity).apply {
            orientation = if (wideLayout) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }

        val sourceEditor = EditText(activity).apply {
            // 固定無障礙識別，避免新增 Terminal 輸入框後測試誤抓 EditText。
            contentDescription = "cpython.editor"
            // 大型程式碼仍由 ActivityStateStore 保存，避免 Bundle 重複保存。
            isSaveEnabled = false
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            textSize = 14f
            minLines = 6
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setText(activity.getString(R.string.python_sample))
            hint = activity.getString(R.string.code_editor_hint)
            isVerticalScrollBarEnabled = true
            // 保留 EditText 原生輸入與游標行為，僅整理輸入區的表面層次。
            background = roundedSurface(INPUT_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: Editable?) {
                    if (e == null) return
                    val kw = Regex("\\b(def|class|return|if|elif|else|for|while|import|from|try|except|finally|with|as|pass|None|True|False|print)\\b")
                    e.getSpans(0, e.length, ForegroundColorSpan::class.java).forEach { e.removeSpan(it) }
                    kw.findAll(e).forEach { m ->
                        e.setSpan(ForegroundColorSpan(Color.rgb(105, 82, 119)), m.range.first, m.range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            })
        }

        val runButton = Button(activity).apply {
            text = activity.getString(R.string.run_python)
            contentDescription = "cpython.run"
            isEnabled = false
            minHeight = dp(48)
            isAllCaps = false
            backgroundTintList = ColorStateList.valueOf(ACCENT_COLOR)
            setTextColor(Color.WHITE)
            setOnClickListener { onRunClick() }
        }
        val installWheelButton = Button(activity).apply {
            text = activity.getString(R.string.install_wheel)
            contentDescription = "cpython.install-wheel"
            isEnabled = false
            minHeight = dp(48)
            isAllCaps = false
            backgroundTintList = ColorStateList.valueOf(ACCENT_SOFT_COLOR)
            setTextColor(ACCENT_COLOR)
            setOnClickListener { onInstallWheelClick() }
        }

        val tabs = mutableMapOf<String, String>()
        var activeTab = "main.py"
        tabs[activeTab] = sourceEditor.text.toString()
        val tabRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun renderTabs() {
            tabRow.removeAllViews()
            tabs.keys.forEach { name ->
                tabRow.addView(Button(activity).apply {
                    text = if (name == activeTab) "● $name" else name
                    isAllCaps = false; minHeight = dp(40)
                    setOnClickListener {
                        tabs[activeTab] = sourceEditor.text.toString()
                        activeTab = name
                        sourceEditor.setText(tabs[name] ?: "")
                        renderTabs()
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            tabRow.addView(Button(activity).apply {
                text = "＋"; isAllCaps = false; minHeight = dp(40)
                setOnClickListener {
                    tabs[activeTab] = sourceEditor.text.toString()
                    var n = tabs.size + 1
                    while (tabs.containsKey("script$n.py")) n++
                    activeTab = "script$n.py"; tabs[activeTab] = ""
                    sourceEditor.setText("")
                    renderTabs()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        renderTabs()
        val editorSection = createPanel()
        editorSection.addView(
            sectionHeading("程式編輯器", "編輯並執行 Python 程式"),
            wrapContent()
        )
        editorSection.addView(tabRow, wrapContent())
        val lineNumbers = TextView(activity).apply {
            typeface = Typeface.MONOSPACE; textSize = 14f
            setTextColor(MUTED_COLOR); gravity = Gravity.TOP or Gravity.END
            setPadding(dp(4), dp(12), dp(6), dp(12)); text = "1"
        }
        sourceEditor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                val lines = (e?.count { it == '\n' } ?: 0) + 1
                lineNumbers.text = (1..lines).joinToString("\n")
            }
        })
        val editorRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        editorRow.addView(lineNumbers, LinearLayout.LayoutParams(dp(36), LinearLayout.LayoutParams.MATCH_PARENT))
        editorRow.addView(sourceEditor, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        editorSection.addView(
            editorRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { topMargin = dp(8) }
        )
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actions.addView(runButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = dp(6) })
        actions.addView(installWheelButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(6) })
        val fileActions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fileActions.addView(Button(activity).apply {
            text = "開啟檔案"; isAllCaps = false; minHeight = dp(48)
            setOnClickListener { onOpenFileClick() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        fileActions.addView(Button(activity).apply {
            text = "儲存檔案"; isAllCaps = false; minHeight = dp(48)
            setOnClickListener { onSaveFileClick() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        editorSection.addView(fileActions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        editorSection.addView(actions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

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
            hint = "輸入 Shell 命令"
            textSize = 14f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedSurface(INPUT_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(10))
        }
        val sendTerminalCommandButton = Button(activity).apply {
            text = "執行"
            contentDescription = "cpython.terminal.send"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener {
                val command = terminalCommandInput.text.toString()
                if (command.isNotBlank()) onTerminalCommand(command)
            }
        }
        terminalCommandInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                val command = terminalCommandInput.text.toString()
                if (command.isNotBlank()) onTerminalCommand(command)
                true
            } else false
        }

        val terminalCommandRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(terminalCommandInput, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(8) })
            addView(sendTerminalCommandButton, LinearLayout.LayoutParams(
                dp(76), LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        val outputSection = createPanel()
        outputSection.addView(
            sectionHeading("終端機", "互動式 Android Shell · PTY"),
            wrapContent()
        )
        outputSection.addView(
            outputScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { topMargin = dp(8) }
        )
        outputSection.addView(
            terminalCommandRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // 套件安裝與編輯器字體控制屬於編輯工作區，不放在 Terminal 區域。
        val packageRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val packageInput = EditText(activity).apply {
            hint = "PyPI 套件名，如 requests"
            setSingleLine(true)
            textSize = 14f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedSurface(INPUT_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(10))
        }
        packageInput.contentDescription = "cpython.package.name"
        packageRow.addView(packageInput, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = dp(8) })
        packageRow.addView(Button(activity).apply {
            text = "安裝套件"
            contentDescription = "cpython.package.install"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener {
                val name = packageInput.text.toString().trim()
                if (name.isNotEmpty()) onInstallPackage(name)
            }
        }, LinearLayout.LayoutParams(dp(110), LinearLayout.LayoutParams.WRAP_CONTENT))
        editorSection.addView(packageRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        val editorSettingsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        editorSettingsRow.addView(Button(activity).apply {
            text = "字體＋"; isAllCaps = false; minHeight = dp(40)
            contentDescription = "cpython.editor.font.increase"
            setOnClickListener {
                sourceEditor.textSize =
                    (sourceEditor.textSize / activity.resources.displayMetrics.scaledDensity) + 1f
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        editorSettingsRow.addView(Button(activity).apply {
            text = "字體－"; isAllCaps = false; minHeight = dp(40)
            contentDescription = "cpython.editor.font.decrease"
            setOnClickListener {
                sourceEditor.textSize = (
                    (sourceEditor.textSize / activity.resources.displayMetrics.scaledDensity) - 1f
                ).coerceAtLeast(10f)
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        editorSection.addView(editorSettingsRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        val terminalHeadingRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionHeading("終端機", "互動式 Android Shell · PTY"),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(activity).apply {
                text = "清空"
                contentDescription = "cpython.terminal.clear"
                isAllCaps = false
                minHeight = dp(40)
                setOnClickListener { outputView.clearTerminal() }
            }, LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        outputSection.removeAllViews()
        outputSection.addView(terminalHeadingRow, wrapContent())
        outputSection.addView(outputScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(8) })
        outputSection.addView(terminalCommandRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        // 手機使用獨立工作區切換，讓編輯器與終端機各自佔滿可用空間；
        // 平板與橫向大螢幕仍保留並列操作。
        val editorWorkspaceButton = Button(activity).apply {
            text = "編輯器"
            contentDescription = "cpython.workspace.editor"
            isAllCaps = false
            minHeight = dp(44)
            backgroundTintList = ColorStateList.valueOf(ACCENT_COLOR)
            setTextColor(Color.WHITE)
        }
        val terminalWorkspaceButton = Button(activity).apply {
            text = "終端機"
            contentDescription = "cpython.workspace.terminal"
            isAllCaps = false
            minHeight = dp(44)
            backgroundTintList = ColorStateList.valueOf(ACCENT_SOFT_COLOR)
            setTextColor(ACCENT_COLOR)
        }
        val workspaceNavigation = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(editorWorkspaceButton, LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            addView(terminalWorkspaceButton, LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        }
        fun showWorkspace(showEditor: Boolean) {
            editorSection.visibility = if (showEditor) View.VISIBLE else View.GONE
            outputSection.visibility = if (showEditor) View.GONE else View.VISIBLE
            editorWorkspaceButton.backgroundTintList = ColorStateList.valueOf(
                if (showEditor) ACCENT_COLOR else ACCENT_SOFT_COLOR
            )
            editorWorkspaceButton.setTextColor(if (showEditor) Color.WHITE else ACCENT_COLOR)
            terminalWorkspaceButton.backgroundTintList = ColorStateList.valueOf(
                if (showEditor) ACCENT_SOFT_COLOR else ACCENT_COLOR
            )
            terminalWorkspaceButton.setTextColor(if (showEditor) ACCENT_COLOR else Color.WHITE)
        }
        editorWorkspaceButton.setOnClickListener { showWorkspace(true) }
        terminalWorkspaceButton.setOnClickListener { showWorkspace(false) }

        if (wideLayout) {
            workspaceNavigation.visibility = View.GONE
            workspace.addView(editorSection, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1.15f
            ).apply { marginEnd = dp(8) })
            workspace.addView(outputSection, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 0.85f
            ).apply { marginStart = dp(8) })
        } else {
            showWorkspace(true)
            workspace.addView(editorSection, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            ))
            workspace.addView(outputSection, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            ))
            root.addView(workspaceNavigation, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }
        root.addView(workspace, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        return WorkspaceViews(
            root = root,
            statusView = statusView,
            sourceEditor = sourceEditor,
            runButton = runButton,
            installWheelButton = installWheelButton,
            outputView = outputView,
            terminalCommandInput = terminalCommandInput,
            sendTerminalCommandButton = sendTerminalCommandButton
        )
    }

    /** 每個工作區面板使用一致的留白與圓角，避免內容直接貼在頁面背景上。 */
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
        // 延續既有暖色背景與紫色主色，不在這次改版更換品牌配色。
        val BACKGROUND_COLOR = Color.rgb(247, 244, 239)
        val ACCENT_COLOR = Color.rgb(105, 82, 119)
        val ACCENT_SOFT_COLOR = Color.rgb(239, 232, 243)
        val INK_COLOR = Color.rgb(55, 47, 58)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
        val STATUS_COLOR = Color.rgb(72, 99, 79)
        val STATUS_SURFACE_COLOR = Color.rgb(239, 243, 237)
        val STATUS_BORDER_COLOR = Color.rgb(218, 228, 215)
        val PANEL_SURFACE_COLOR = Color.rgb(255, 253, 250)
        val INPUT_SURFACE_COLOR = Color.rgb(255, 255, 255)
        val OUTPUT_SURFACE_COLOR = Color.rgb(250, 248, 245)
        val PANEL_BORDER_COLOR = Color.rgb(230, 224, 217)
    }
}
