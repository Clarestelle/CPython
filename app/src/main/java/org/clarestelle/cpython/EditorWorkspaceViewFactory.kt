package org.clarestelle.cpython

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** 編輯器工作區的 UI 契約；不持有 PTY 或終端機狀態。 */
internal data class EditorWorkspaceViews(
    val panel: LinearLayout,
    val sourceEditor: EditText,
    val runButton: Button,
    val installWheelButton: Button
)

/** 編輯器專屬 UI 建立器；檔案、執行與套件操作仍透過既有回呼交給 Activity。 */
internal class EditorWorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit,
        onSaveFileClick: () -> Unit,
        onOpenFileClick: () -> Unit,
        onInstallPackage: (String) -> Unit
    ): EditorWorkspaceViews {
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

        val projectStore = EditorProjectFileStore(activity.filesDir)
        val tabs = linkedMapOf<String, String>()
        val projectFilesByTab = mutableMapOf<String, java.io.File>()
        val savedContents = mutableMapOf<String, String>()
        var activeTab = "main.py"
        tabs[activeTab] = sourceEditor.text.toString()
        val tabRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val tabButtons = mutableMapOf<String, Button>()
        val documentStatus = TextView(activity).apply {
            contentDescription = "cpython.editor.document-status"
            textSize = 11f
            setTextColor(MUTED_COLOR)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun updateDocumentStatus() {
            val content = sourceEditor.text
            val cursor = sourceEditor.selectionStart.coerceAtLeast(0).coerceAtMost(content.length)
            val line = content.subSequence(0, cursor).count { it == '\n' } + 1
            val lineStart = content.toString().lastIndexOf('\n', cursor - 1)
            val column = cursor - lineStart
            val file = projectFilesByTab[activeTab]
            val dirty = savedContents[activeTab]?.let { it != content.toString() } ?: true
            val name = file?.name ?: activeTab
            documentStatus.text = "$name  ·  第 $line 行，第 $column 列  ·  ${if (dirty) "未儲存" else "已儲存"}"
        }
        fun tabLabel(name: String): String {
            val displayName = projectFilesByTab[name]?.name ?: name
            val dirty = savedContents[name]?.let { it != tabs[name] } ?: true
            return (if (name == activeTab) "● " else "") +
                (if (dirty) "• " else "") + displayName
        }
        fun updateActiveTabLabel() {
            tabButtons[activeTab]?.text = tabLabel(activeTab)
        }
        fun renderTabs() {
            tabRow.removeAllViews()
            tabButtons.clear()
            tabs.keys.forEach { name ->
                val displayName = projectFilesByTab[name]?.name ?: name
                val tabButton = Button(activity).apply {
                    text = tabLabel(name)
                    contentDescription = "cpython.editor.tab.$displayName"
                    isAllCaps = false
                    minHeight = dp(40)
                    setOnClickListener {
                        tabs[activeTab] = sourceEditor.text.toString()
                        activeTab = name
                        sourceEditor.setText(tabs[name] ?: "")
                        sourceEditor.setSelection(sourceEditor.text.length)
                        renderTabs()
                        updateDocumentStatus()
                    }
                }
                tabButtons[name] = tabButton
                tabRow.addView(tabButton, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
            }
            tabRow.addView(Button(activity).apply {
                text = "＋"
                contentDescription = "cpython.editor.new-tab"
                isAllCaps = false
                minHeight = dp(40)
                setOnClickListener {
                    tabs[activeTab] = sourceEditor.text.toString()
                    var n = tabs.size + 1
                    while (tabs.containsKey("script$n.py")) n++
                    activeTab = "script$n.py"
                    tabs[activeTab] = ""
                    sourceEditor.setText("")
                    renderTabs()
                    updateDocumentStatus()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        renderTabs()
        val configuration = activity.resources.configuration
        val isWideEditor = configuration.smallestScreenWidthDp >= 600 &&
            configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val editorSection = createPanel()
        // 平板常駐專案側欄；手機預設收合，避免檔案清單擠壓程式碼編輯區。
        val projectExplorer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = roundedSurface(PANEL_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(12))
            visibility = if (isWideEditor) View.VISIBLE else View.GONE
        }
        val editorPane = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val editorBody = LinearLayout(activity).apply {
            orientation = if (isWideEditor) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val editorHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionHeading("程式編輯器", "編輯並執行 Python 程式"),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val projectToggleButton = Button(activity).apply {
            text = "專案"
            contentDescription = "cpython.project.toggle"
            isAllCaps = false
            minHeight = dp(36)
            visibility = if (isWideEditor) View.GONE else View.VISIBLE
            setOnClickListener {
                projectExplorer.visibility =
                    if (projectExplorer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        editorHeader.addView(projectToggleButton, LinearLayout.LayoutParams(
            dp(76), LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        editorSection.addView(editorHeader, wrapContent())
        val tabScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        editorPane.addView(tabScroll, wrapContent())

        // 精簡工具列沿用 DroidPy EditorPane 的操作密度，不更換既有品牌配色。
        val editorToolbar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        editorToolbar.addView(Button(activity).apply {
            text = "搜尋"
            contentDescription = "cpython.editor.search"
            isAllCaps = false
            minHeight = dp(36)
            setOnClickListener { showSearchReplaceDialog(sourceEditor, ::updateDocumentStatus) }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        editorToolbar.addView(Button(activity).apply {
            text = "整理"
            contentDescription = "cpython.editor.format"
            isAllCaps = false
            minHeight = dp(36)
            setOnClickListener {
                val original = sourceEditor.text.toString()
                val cursor = sourceEditor.selectionStart.coerceAtLeast(0)
                val hadFinalNewline = original.endsWith("\n")
                val cleaned = original.lines().joinToString("\n") { it.trimEnd() }
                val formatted = cleaned.trimEnd() + if (hadFinalNewline) "\n" else ""
                sourceEditor.setText(formatted)
                sourceEditor.setSelection(cursor.coerceAtMost(formatted.length))
                updateDocumentStatus()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val symbolsToggleButton = Button(activity).apply {
            text = "符號"
            contentDescription = "cpython.editor.symbols"
            isAllCaps = false
            minHeight = dp(36)
        }
        editorToolbar.addView(symbolsToggleButton, LinearLayout.LayoutParams(
            dp(64), LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        editorPane.addView(editorToolbar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) })

        val symbolBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val symbolScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(symbolBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val editorSymbols = listOf("()", "[]", "{}", "''", "\"\"", ":", "=", "->", "#", "@", "_", "/")
        editorSymbols.forEachIndexed { index, symbol ->
            symbolBar.addView(Button(activity).apply {
                text = symbol
                contentDescription = "cpython.editor.symbol.$index"
                isAllCaps = false
                minWidth = dp(42)
                minHeight = dp(36)
                setOnClickListener {
                    val start = sourceEditor.selectionStart.coerceAtLeast(0)
                        .coerceAtMost(sourceEditor.text.length)
                    val end = sourceEditor.selectionEnd.coerceAtLeast(start)
                        .coerceAtMost(sourceEditor.text.length)
                    sourceEditor.text.replace(start, end, symbol)
                    val insidePair = symbol in setOf("()", "[]", "{}", "''", "\"\"")
                    sourceEditor.setSelection((start + if (insidePair) 1 else symbol.length)
                        .coerceAtMost(sourceEditor.text.length))
                    sourceEditor.requestFocus()
                    updateDocumentStatus()
                }
            }, LinearLayout.LayoutParams(dp(44), LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(4) })
        }
        symbolsToggleButton.setOnClickListener {
            symbolScroll.visibility = if (symbolScroll.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        editorPane.addView(symbolScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(2) })

        // 專案檔案清單只管理 Editor 文件，不接觸 Shell 或 PTY。
        val projectFileList = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun renderProjectFiles() {
            projectFileList.removeAllViews()
            val files = runCatching { projectStore.listPythonFiles() }.getOrElse { failure ->
                projectFileList.addView(TextView(activity).apply {
                    text = "無法讀取專案：${failure.message ?: failure.javaClass.simpleName}"
                    setTextColor(Color.RED)
                })
                return
            }
            if (files.isEmpty()) {
                projectFileList.addView(TextView(activity).apply {
                    text = "尚無專案檔案。按「＋」建立第一個檔案。"
                    textSize = 11f
                    setTextColor(MUTED_COLOR)
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                })
            } else {
                files.forEach { file ->
                    val key = "project:${file.name}"
                    projectFileList.addView(Button(activity).apply {
                        text = (if (key == activeTab) "● " else "  ") + file.name
                        contentDescription = "cpython.project.file.${file.name}"
                        isAllCaps = false
                        gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        minHeight = dp(36)
                        setOnClickListener {
                            runCatching { projectStore.read(file) }
                                .onSuccess { content ->
                                    tabs[activeTab] = sourceEditor.text.toString()
                                    if (!tabs.containsKey(key)) {
                                        tabs[key] = content
                                        savedContents[key] = content
                                        projectFilesByTab[key] = file
                                    }
                                    activeTab = key
                                    sourceEditor.setText(tabs[key] ?: content)
                                    sourceEditor.setSelection(sourceEditor.text.length)
                                    renderProjectFiles()
                                    renderTabs()
                                    updateDocumentStatus()
                                }
                                .onFailure { failure ->
                                    AlertDialog.Builder(activity)
                                        .setTitle("無法開啟檔案")
                                        .setMessage(failure.message ?: failure.javaClass.simpleName)
                                        .setPositiveButton("確定", null)
                                        .show()
                                }
                        }
                    }, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ))
                }
            }
        }
        val projectHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                text = "專案"
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(INK_COLOR)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(activity).apply {
                text = "＋"
                contentDescription = "cpython.project.create"
                isAllCaps = false
                minHeight = dp(36)
                setOnClickListener {
                    val nameInput = EditText(activity).apply {
                        setSingleLine(true)
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        hint = "例如：utils.py"
                        setText("script.py")
                        setSelection(text.length)
                    }
                    AlertDialog.Builder(activity)
                        .setTitle("建立 Python 檔案")
                        .setView(nameInput)
                        .setNegativeButton("取消", null)
                        .setPositiveButton("建立") { _, _ ->
                            runCatching { projectStore.createPythonFile(nameInput.text.toString()) }
                                .onSuccess { file ->
                                    val key = "project:${file.name}"
                                    val content = projectStore.read(file)
                                    tabs[key] = content
                                    savedContents[key] = content
                                    projectFilesByTab[key] = file
                                    activeTab = key
                                    sourceEditor.setText(content)
                                    renderProjectFiles()
                                    renderTabs()
                                    updateDocumentStatus()
                                }
                                .onFailure { failure ->
                                    AlertDialog.Builder(activity)
                                        .setTitle("無法建立檔案")
                                        .setMessage(failure.message ?: failure.javaClass.simpleName)
                                        .setPositiveButton("確定", null)
                                        .show()
                                }
                        }
                        .show()
                }
            })
            addView(Button(activity).apply {
                text = "↻"
                contentDescription = "cpython.project.refresh"
                isAllCaps = false
                minHeight = dp(36)
                setOnClickListener { renderProjectFiles() }
            })
        }
        val projectScroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = true
            addView(projectFileList, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        projectExplorer.addView(projectHeader, wrapContent())
        projectExplorer.addView(projectScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(4) })
        val projectSaveButton = Button(activity).apply {
            text = "儲存"
            contentDescription = "cpython.project.save"
            isAllCaps = false
            minHeight = dp(40)
            setOnClickListener {
                val file = projectFilesByTab[activeTab]
                if (file == null) {
                    AlertDialog.Builder(activity)
                        .setTitle("尚未加入專案")
                        .setMessage("目前分頁是暫存文件。請先使用「＋」建立專案檔，再將內容貼入該檔案。")
                        .setPositiveButton("確定", null)
                        .show()
                } else {
                    runCatching { projectStore.write(file, sourceEditor.text.toString()) }
                        .onSuccess {
                            tabs[activeTab] = sourceEditor.text.toString()
                            savedContents[activeTab] = sourceEditor.text.toString()
                            renderTabs()
                            renderProjectFiles()
                            updateDocumentStatus()
                        }
                        .onFailure { failure ->
                            AlertDialog.Builder(activity)
                                .setTitle("儲存失敗")
                                .setMessage(failure.message ?: failure.javaClass.simpleName)
                                .setPositiveButton("確定", null)
                                .show()
                        }
                }
            }
        }
        projectExplorer.addView(projectSaveButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        renderProjectFiles()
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
                tabs[activeTab] = e?.toString().orEmpty()
                updateActiveTabLabel()
                updateDocumentStatus()
            }
        })
        sourceEditor.setOnClickListener { updateDocumentStatus() }
        val editorRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        editorRow.addView(lineNumbers, LinearLayout.LayoutParams(dp(36), LinearLayout.LayoutParams.MATCH_PARENT))
        editorRow.addView(sourceEditor, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        editorPane.addView(documentStatus, wrapContent())
        updateDocumentStatus()
        editorPane.addView(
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
            setOnClickListener {
                // 外部文件另開暫存分頁，避免「儲存專案檔」覆寫先前選取的專案文件。
                var n = tabs.size + 1
                while (tabs.containsKey("external$n.py")) n++
                tabs[activeTab] = sourceEditor.text.toString()
                activeTab = "external$n.py"
                tabs[activeTab] = ""
                sourceEditor.setText("")
                renderTabs()
                updateDocumentStatus()
                onOpenFileClick()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        fileActions.addView(Button(activity).apply {
            text = "儲存檔案"; isAllCaps = false; minHeight = dp(48)
            setOnClickListener { onSaveFileClick() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        editorPane.addView(fileActions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        editorPane.addView(actions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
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
        editorPane.addView(packageRow, LinearLayout.LayoutParams(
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
        editorPane.addView(editorSettingsRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        if (isWideEditor) {
            editorBody.addView(projectExplorer, LinearLayout.LayoutParams(
                dp(168), LinearLayout.LayoutParams.MATCH_PARENT
            ))
            editorBody.addView(View(activity).apply {
                background = roundedSurface(PANEL_BORDER_COLOR, Color.TRANSPARENT, dp(1))
            }, LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
            editorBody.addView(editorPane, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
            ).apply { marginStart = dp(8) })
        } else {
            editorBody.addView(projectExplorer, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(156)
            ))
            editorBody.addView(editorPane, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            ))
        }
        editorSection.addView(editorBody, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(6) })

        return EditorWorkspaceViews(
            panel = editorSection,
            sourceEditor = sourceEditor,
            runButton = runButton,
            installWheelButton = installWheelButton
        )
    }

    /** 搜尋規則獨立於 Runtime；支援文字、正規表示式、大小寫與全字匹配。 */
    private fun showSearchReplaceDialog(sourceEditor: EditText, onCursorChanged: () -> Unit) {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val selectionStart = sourceEditor.selectionStart.coerceAtLeast(0)
            .coerceAtMost(sourceEditor.text.length)
        val selectionEnd = sourceEditor.selectionEnd.coerceAtLeast(selectionStart)
            .coerceAtMost(sourceEditor.text.length)
        val selectedText = sourceEditor.text.substring(selectionStart, selectionEnd)
        val searchInput = EditText(activity).apply {
            hint = "搜尋內容"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (selectedText.isNotBlank()) setText(selectedText)
        }
        val replaceInput = EditText(activity).apply {
            hint = "取代為"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val matchCase = CheckBox(activity).apply { text = "區分大小寫" }
        val regex = CheckBox(activity).apply { text = "正規表示式" }
        val wholeWord = CheckBox(activity).apply { text = "全字匹配" }
        val status = TextView(activity).apply {
            text = "可搜尋文字或正規表示式。"
            textSize = 12f
            setTextColor(MUTED_COLOR)
            setPadding(0, dp(6), 0, dp(4))
        }
        content.addView(searchInput, wrapContent())
        content.addView(replaceInput, wrapContent())
        content.addView(matchCase, wrapContent())
        content.addView(regex, wrapContent())
        content.addView(wholeWord, wrapContent())
        content.addView(status, wrapContent())

        fun compileCurrentPattern(): Pattern? {
            val query = searchInput.text.toString()
            if (query.isEmpty()) {
                status.text = "請先輸入搜尋內容。"
                return null
            }
            return runCatching {
                EditorSearchEngine.compile(
                    query,
                    EditorSearchOptions(
                        matchCase = matchCase.isChecked,
                        regex = regex.isChecked,
                        wholeWord = wholeWord.isChecked
                    )
                )
            }.onFailure { failure ->
                status.text = when (failure) {
                    is PatternSyntaxException -> "正規表示式錯誤：${failure.description}"
                    else -> failure.message ?: failure.javaClass.simpleName
                }
            }.getOrNull()
        }

        fun findNext(pattern: Pattern): Boolean {
            val text = sourceEditor.text.toString()
            val start = sourceEditor.selectionEnd.takeIf { it >= 0 } ?: 0
            val match = EditorSearchEngine.findNext(text, pattern, start)
            if (match == null) {
                status.text = "找不到符合項目。"
                return false
            }
            sourceEditor.requestFocus()
            sourceEditor.setSelection(match.start, match.end)
            onCursorChanged()
            val before = text.substring(0, match.start)
            val line = before.count { it == '\n' } + 1
            val lineStart = before.lastIndexOf('\n') + 1
            val column = match.start - lineStart + 1
            status.text = "已定位到第 $line 行、第 $column 列。"
            return true
        }

        val actionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        actionRow.addView(Button(activity).apply {
            text = "尋找下一個"
            contentDescription = "cpython.editor.search.next"
            isAllCaps = false
            minHeight = dp(44)
            setOnClickListener {
                compileCurrentPattern()?.let(::findNext)
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        actionRow.addView(Button(activity).apply {
            text = "取代"
            contentDescription = "cpython.editor.search.replace"
            isAllCaps = false
            minHeight = dp(44)
            setOnClickListener {
                val pattern = compileCurrentPattern() ?: return@setOnClickListener
                val oldText = sourceEditor.text.toString()
                val start = sourceEditor.selectionStart
                val end = sourceEditor.selectionEnd
                val result = runCatching {
                    EditorSearchEngine.replaceSelection(
                        oldText,
                        start,
                        end,
                        pattern,
                        replaceInput.text.toString(),
                        regexReplacement = regex.isChecked
                    )
                }.onFailure { failure ->
                    status.text = failure.message ?: failure.javaClass.simpleName
                }.getOrNull()
                if (result == null) {
                    status.text = "先選取一個搜尋結果，再按「取代」。"
                } else {
                    sourceEditor.setText(result.text)
                    sourceEditor.setSelection(start.coerceAtMost(result.text.length))
                    onCursorChanged()
                    status.text = "已取代 1 個項目。"
                }
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        actionRow.addView(Button(activity).apply {
            text = "全部取代"
            contentDescription = "cpython.editor.search.replace-all"
            isAllCaps = false
            minHeight = dp(44)
            setOnClickListener {
                val pattern = compileCurrentPattern() ?: return@setOnClickListener
                val oldCursor = sourceEditor.selectionStart.coerceAtLeast(0)
                val result = runCatching {
                    EditorSearchEngine.replaceAll(
                        sourceEditor.text.toString(),
                        pattern,
                        replaceInput.text.toString(),
                        regexReplacement = regex.isChecked
                    )
                }.onFailure { failure ->
                    status.text = failure.message ?: failure.javaClass.simpleName
                }.getOrNull() ?: return@setOnClickListener
                sourceEditor.setText(result.text)
                sourceEditor.setSelection(oldCursor.coerceAtMost(result.text.length))
                onCursorChanged()
                status.text = "已全部取代 ${result.replacements} 個項目。"
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(actionRow, wrapContent())

        AlertDialog.Builder(activity)
            .setTitle("搜尋／取代")
            .setView(content)
            .setPositiveButton("完成", null)
            .show()
    }

    /** 編輯器面板維持獨立表面與一致留白。 */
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
        val ACCENT_COLOR = Color.rgb(105, 82, 119)
        val ACCENT_SOFT_COLOR = Color.rgb(239, 232, 243)
        val INK_COLOR = Color.rgb(55, 47, 58)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
        val PANEL_SURFACE_COLOR = Color.rgb(255, 253, 250)
        val INPUT_SURFACE_COLOR = Color.rgb(255, 255, 255)
        val PANEL_BORDER_COLOR = Color.rgb(230, 224, 217)
    }
}
