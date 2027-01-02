package org.clarestelle.cpython

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import org.clarestelle.cpython.ui.CpythonDesignTokens as T

/** Editor UI contract; all file and execution work remains owned by Activity callbacks. */
internal data class EditorWorkspaceViews(
    val panel: LinearLayout,
    val sourceEditor: EditText,
    val runButton: ImageButton,
    val installWheelButton: Button,
    val fileActions: LinearLayout,
    val symbolToggleButton: ImageButton,
    val documentNameView: TextView,
    val refreshPreferences: () -> Unit
)

/** Rebuilt code workspace: a full-height source editor and a compact action bar. */
internal class EditorWorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit,
        onSaveFileClick: (String, String) -> Unit,
        onOpenFileClick: ((String, String) -> Unit) -> Unit,
        onCreateDocument: (String) -> Boolean,
        onDocumentExists: (String) -> Boolean,
        onInstallPackage: (String) -> Unit,
        initialDocumentName: String = "main.py"
    ): EditorWorkspaceViews {
        // 設定與編輯器共用既有 SharedPreferences，預設值與 SettingsActivity 一致。
        val editorPrefs = activity.getSharedPreferences(EDITOR_PREFERENCES, Activity.MODE_PRIVATE)
        val sourceEditor = EditText(activity).apply {
            contentDescription = "cpython.editor"
            isSaveEnabled = false
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            textSize = activity.getSharedPreferences(EDITOR_PREFERENCES, Activity.MODE_PRIVATE)
                .getFloat(EDITOR_FONT_SIZE_SP, 14f)
            minLines = 12
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setText(activity.getString(R.string.python_sample))
            hint = activity.getString(R.string.code_editor_hint)
            isVerticalScrollBarEnabled = true
            background = null
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(editable: Editable?) {
                    if (editable == null) return
                    editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)
                        .forEach(editable::removeSpan)
                    // 關閉高亮時清除舊色彩；重新開啟後，下一次文字變更即恢復高亮。
                    if (!editorPrefs.getBoolean(T.EDITOR_SYNTAX_HIGHLIGHT, true)) return
                    KEYWORDS.findAll(editable).forEach { match ->
                        editable.setSpan(
                            ForegroundColorSpan(KEYWORD_COLOR),
                            match.range.first,
                            match.range.last + 1,
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                }
            })
        }

        // Enter 自動延續目前行首縮排；若上一行以冒號結尾，再增加四個空格。
        var applyingAutoIndent = false
        sourceEditor.addTextChangedListener(object : TextWatcher {
            private var changedStart = -1
            private var insertedCount = 0

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                changedStart = start
                insertedCount = after
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(editable: Editable?) {
                if (applyingAutoIndent || editable == null || insertedCount != 1 ||
                    changedStart < 0 || changedStart >= editable.length ||
                    editable[changedStart] != '\n' ||
                    !editorPrefs.getBoolean(T.EDITOR_AUTO_INDENT, true)
                ) return

                val lineStart = editable.lastIndexOf("\n", (changedStart - 1).coerceAtLeast(0))
                    .let { if (it < 0) 0 else it + 1 }
                val previousLine = editable.subSequence(lineStart, changedStart).toString()
                val indentation = previousLine.takeWhile { it == ' ' || it == '\t' }
                val extraIndent = if (previousLine.trimEnd().endsWith(":")) "    " else ""
                val continuation = indentation + extraIndent
                if (continuation.isEmpty()) return

                applyingAutoIndent = true
                try {
                    editable.insert(changedStart + 1, continuation)
                    sourceEditor.setSelection(changedStart + 1 + continuation.length)
                } finally {
                    applyingAutoIndent = false
                }
            }
        })

        val runButton = iconButton(
            icon = android.R.drawable.ic_media_play,
            description = "cpython.run",
            tint = ACCENT_COLOR,
            action = onRunClick
        ).apply {
            isEnabled = false
            // Run 由外層 40dp 主列置中；實際按鈕與觸控範圍為 24dp。
            setPadding(dp(2), dp(2), dp(2), dp(2))
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                tooltipText = activity.getString(R.string.run_python)
            }
        }
        // Wheel 入口由 SettingsActivity 提供；保留舊 UI 契約供 Activity 狀態與測試相容。
        val installWheelButton = Button(activity).apply {
            text = activity.getString(R.string.install_wheel)
            contentDescription = "cpython.install-wheel"
            isEnabled = false
            visibility = android.view.View.GONE
            setOnClickListener { onInstallWheelClick() }
        }

        val documents = linkedMapOf(initialDocumentName to sourceEditor.text.toString())
        var activeDocument = initialDocumentName
        // 當前文件名稱與活動文件同步，顯示在頂部設定按鈕旁。
        val documentNameView = TextView(activity).apply {
            text = activeDocument
            contentDescription = "cpython.editor.active-document"
            textSize = 14f
            setTextColor(ACCENT_COLOR)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        // 文件清單不再佔用編輯器高度；從頂部目前檔名開啟切換對話框。
        sourceEditor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                documents[activeDocument] = s?.toString().orEmpty()
            }
        })

        documentNameView.apply {
            isClickable = true
            isFocusable = true
            setOnClickListener {
                // 切換前先保存目前內容；選取後還原目標文件。
                documents[activeDocument] = sourceEditor.text.toString()
                val names = documents.keys.toTypedArray()
                val selectedIndex = names.indexOf(activeDocument).coerceAtLeast(0)
                android.app.AlertDialog.Builder(activity)
                    .setTitle("切換 Python 文件")
                    .setSingleChoiceItems(names, selectedIndex) { dialog, which ->
                        val selectedName = names[which]
                        activeDocument = selectedName
                        editorPrefs.edit().putString(LAST_DOCUMENT_NAME, selectedName).apply()
                        text = selectedName
                        sourceEditor.setText(documents[selectedName].orEmpty())
                        sourceEditor.setSelection(sourceEditor.text.length)
                        dialog.dismiss()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }

        val lineNumbers = TextView(activity).apply {
            visibility = if (editorPrefs.getBoolean(T.EDITOR_SHOW_LINE_NUMBERS, true)) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }
            typeface = Typeface.MONOSPACE
            textSize = sourceEditor.textSize / activity.resources.displayMetrics.scaledDensity
            setTextColor(MUTED_COLOR)
            gravity = Gravity.TOP or Gravity.END
            setPadding(dp(6), dp(8), dp(6), dp(8))
            text = "1"
        }
        sourceEditor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val count = (s?.count { it == '\n' } ?: 0) + 1
                lineNumbers.text = (1..count).joinToString("\n")
            }
        })

        // 編輯器直接填滿工作區；不再建立歷史檔案分頁列或額外佔用高度。
        val codeEditorSurface = LinearLayout(activity).apply {
            contentDescription = "cpython.editor.surface"
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
            background = null
            addView(lineNumbers, LinearLayout.LayoutParams(dp(42), -1))
            addView(sourceEditor, LinearLayout.LayoutParams(0, -1, 1f))
        }
        val editorSurface = codeEditorSurface

        // 新建檔案與開啟／儲存同屬附加操作，集中交由右側工具列呈現。
        val newDocumentButton = Button(activity).apply {
            text = "+"
            contentDescription = "cpython.editor.new-document"
            isAllCaps = false
            minWidth = dp(24)
            minHeight = dp(24)
            // 新建按鈕縮為 24dp，符號維持置中。
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
            setTextColor(ACCENT_COLOR)
            // 保留一般尺寸按鈕的 Ripple 點擊回饋。
            background = T.rippleSurface(Color.TRANSPARENT, T.BrandTint, dp(8))
            setOnClickListener {
                // 新建先要求輸入名稱，避免無意間建立多個 scriptN.py。
                val nameInput = EditText(activity).apply {
                    contentDescription = "cpython.editor.new-document.name"
                    isSingleLine = true
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    setText("untitled.py")
                    setSelection(text.length)
                    hint = "檔名.py"
                }
                val dialog = android.app.AlertDialog.Builder(activity)
                    .setTitle("新建 Python 檔案")
                    .setMessage("輸入檔案名稱")
                    .setView(nameInput)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("建立", null)
                    .create()
                dialog.setOnShowListener {
                    dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val enteredName = nameInput.text.toString().trim()
                        val fileName = if (enteredName.endsWith(".py", ignoreCase = true)) enteredName else "$enteredName.py"
                        val validName = fileName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*\\.py"))
                        when {
                            enteredName.isBlank() -> nameInput.error = "檔名不可為空"
                            !validName -> nameInput.error = "請使用英文字母、數字或底線，並以 .py 結尾"
                            documents.keys.any { it.equals(fileName, ignoreCase = true) } ||
                                onDocumentExists(fileName) -> nameInput.error = "此檔案名稱已存在"
                            !onCreateDocument(fileName) -> Unit
                            else -> {
                                documents[activeDocument] = sourceEditor.text.toString()
                                activeDocument = fileName
                                editorPrefs.edit().putString(LAST_DOCUMENT_NAME, fileName).apply()
                                documents[activeDocument] = ""
                                documentNameView.text = activeDocument
                                sourceEditor.setText("")
                                sourceEditor.setSelection(0)
                                dialog.dismiss()
                            }
                        }
                    }
                }
                dialog.show()
            }
        }
        // 檔案操作與新建入口集中放在附加功能區；文件切換由目前檔名對話框負責。
        val fileActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // 24dp 按鈕之間統一保留 16dp 空隙，觸控範圍不額外放大。
            addView(newDocumentButton, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginEnd = dp(16)
            })
            addView(iconButton(
                android.R.drawable.ic_menu_upload,
                "cpython.file.open",
                MUTED_COLOR
            ) {
                // Activity 從共用資料夾讀取後，將文件同步回 Editor 分頁狀態。
                onOpenFileClick { name, content ->
                    documents[activeDocument] = sourceEditor.text.toString()
                    activeDocument = name
                    editorPrefs.edit().putString(LAST_DOCUMENT_NAME, name).apply()
                    documents[name] = content
                    documentNameView.text = name
                    sourceEditor.setText(content)
                    sourceEditor.setSelection(sourceEditor.text.length)
                }
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginEnd = dp(16)
            })
            addView(iconButton(
                android.R.drawable.ic_menu_save,
                "cpython.file.save",
                MUTED_COLOR
            ) {
                documents[activeDocument] = sourceEditor.text.toString()
                onSaveFileClick(activeDocument, sourceEditor.text.toString())
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
        }

        // 常用符號面板獨立放在編輯器底部；水平捲動不會改變文字編輯器的輸入狀態。
        val symbolPanel = android.widget.HorizontalScrollView(activity).apply {
            contentDescription = "cpython.editor.symbols.scroll"
            visibility = if (editorPrefs.getBoolean(T.EDITOR_SHOW_SYMBOLS_DEFAULT, false)) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            overScrollMode = android.view.View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setBackgroundColor(Color.rgb(239, 235, 230))
        }
        val symbolRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        val commonSymbols = listOf(
            ":", "=", "()", "[]", "{}", "''", "\"\"",
            "#", ",", ".", "_", "->", "==", "!=", "<=", ">=",
            "+=", "-=", "*=", "//", "**", "%", "@", "\\"
        )
        commonSymbols.forEach { symbol ->
            val symbolButton = TextView(activity).apply {
                text = symbol
                contentDescription = "cpython.editor.symbol." + symbol.hashCode()
                gravity = Gravity.CENTER
                includeFontPadding = false
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(ACCENT_COLOR)
                minWidth = dp(28)
                minHeight = dp(28)
                setPadding(dp(3), 0, dp(3), 0)
                isClickable = true
                isFocusable = true
                // 符號鍵不顯示按壓回饋，保留插入行為。
                background = null
                setOnClickListener {
                    // 依照選取範圍的起訖位置替換；沒有選取時就在游標處插入。
                    val editable = sourceEditor.text
                    val selectionStart = sourceEditor.selectionStart.coerceIn(0, editable.length)
                    val selectionEnd = sourceEditor.selectionEnd.coerceIn(0, editable.length)
                    val start = minOf(selectionStart, selectionEnd)
                    val end = maxOf(selectionStart, selectionEnd)
                    editable.replace(start, end, symbol)
                    val placeInsidePair = editorPrefs.getBoolean(T.EDITOR_AUTO_PAIR_CURSOR, true) &&
                        (symbol == "()" || symbol == "[]" || symbol == "{}" ||
                            symbol == "''" || symbol == "\"\"")
                    sourceEditor.setSelection(start + if (placeInsidePair) 1 else symbol.length)
                    sourceEditor.requestFocus()
                }
            }
            symbolRow.addView(symbolButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)
            ).apply { marginEnd = dp(2) })
        }
        symbolPanel.addView(symbolRow, android.widget.FrameLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, -1
        ))

        lateinit var symbolToggleButton: ImageButton
        symbolToggleButton = iconButton(
            R.drawable.ic_symbols,
            "cpython.editor.symbols.toggle",
            MUTED_COLOR
        ) {
            val showing = symbolPanel.visibility != android.view.View.VISIBLE
            symbolPanel.visibility = if (showing) android.view.View.VISIBLE else android.view.View.GONE
            symbolToggleButton.isSelected = showing
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                symbolToggleButton.stateDescription = if (showing) "常用符號已展開" else "常用符號已收起"
            }
        }

        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), 0, dp(2), 0)
            // 工作區透明並沿用 Activity 根背景；整頁只保留一張背景表面。
            background = null
            addView(editorSurface, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(symbolPanel, LinearLayout.LayoutParams(-1, dp(36)))
        }

        return EditorWorkspaceViews(
            panel = panel,
            sourceEditor = sourceEditor,
            runButton = runButton,
            installWheelButton = installWheelButton,
            fileActions = fileActions,
            symbolToggleButton = symbolToggleButton,
            documentNameView = documentNameView,
            refreshPreferences = {
                // Settings 返回時即時刷新行號、字體與語法高亮，不重建 Editor 或丟失游標。
                val prefs = activity.getSharedPreferences(EDITOR_PREFERENCES, Activity.MODE_PRIVATE)
                sourceEditor.textSize = prefs.getFloat(EDITOR_FONT_SIZE_SP, 14f)
                lineNumbers.visibility = if (prefs.getBoolean(T.EDITOR_SHOW_LINE_NUMBERS, true)) {
                    android.view.View.VISIBLE
                } else {
                    android.view.View.GONE
                }
                lineNumbers.textSize = sourceEditor.textSize /
                    activity.resources.displayMetrics.scaledDensity
                val editable = sourceEditor.text
                editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)
                    .forEach(editable::removeSpan)
                if (prefs.getBoolean(T.EDITOR_SYNTAX_HIGHLIGHT, true)) {
                    KEYWORDS.findAll(editable).forEach { match ->
                        editable.setSpan(
                            ForegroundColorSpan(KEYWORD_COLOR),
                            match.range.first,
                            match.range.last + 1,
                            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    }
                }
            }
        )
    }

    private fun iconButton(
        icon: Int,
        description: String,
        tint: Int,
        action: () -> Unit
    ) = ImageButton(activity).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
        contentDescription = description
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            tooltipText = description.substringAfterLast('.').replace('-', ' ')
        }
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        // 檔案與執行圖示統一保留 2dp 內距及 24dp 尺寸。
        setPadding(dp(2), dp(2), dp(2), dp(2))
        minimumWidth = dp(24)
        minimumHeight = dp(24)
        // 檔案操作圖示維持 24dp，並保留 Ripple 點擊回饋。
        background = T.rippleSurface(Color.TRANSPARENT, T.BrandTint, dp(8))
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
        const val EDITOR_PREFERENCES = "editor_preferences"
        const val EDITOR_FONT_SIZE_SP = "font_size_sp"
        const val LAST_DOCUMENT_NAME = "last_document_name"
        val KEYWORDS = Regex("\\b(def|class|return|if|elif|else|for|while|import|from|try|except|finally|with|as|pass|None|True|False|print)\\b")
        val ACCENT_COLOR = Color.rgb(105, 82, 119)
        val KEYWORD_COLOR = Color.rgb(105, 82, 119)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
    }
}
