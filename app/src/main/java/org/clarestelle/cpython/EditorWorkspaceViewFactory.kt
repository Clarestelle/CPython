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
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView

/** Editor UI contract; all file and execution work remains owned by Activity callbacks. */
internal data class EditorWorkspaceViews(
    val panel: LinearLayout,
    val sourceEditor: EditText,
    val runButton: ImageButton,
    val installWheelButton: Button,
    val fileActions: LinearLayout,
    val documentNameView: TextView
)

/** Rebuilt code workspace: document tabs, a spacious source editor, and a compact action bar. */
internal class EditorWorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit,
        onSaveFileClick: () -> Unit,
        onOpenFileClick: () -> Unit,
        onInstallPackage: (String) -> Unit
    ): EditorWorkspaceViews {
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

        val runButton = iconButton(
            icon = android.R.drawable.ic_media_play,
            description = "cpython.run",
            tint = ACCENT_COLOR,
            action = onRunClick
        ).apply {
            isEnabled = false
            // 主操作圖示略大；保留無邊框點擊回饋，不再套第二層色塊。
            setPadding(dp(14), dp(14), dp(14), dp(14))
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

        val documents = linkedMapOf("main.py" to sourceEditor.text.toString())
        var activeDocument = "main.py"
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
        val tabRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun renderTabs() {
            tabRow.removeAllViews()
            documents.keys.forEach { name ->
                tabRow.addView(Button(activity).apply {
                    text = if (name == activeDocument) "● $name" else name
                    contentDescription = "cpython.editor.tab.$name"
                    isAllCaps = false
                    minHeight = dp(36)
                    setTextColor(if (name == activeDocument) ACCENT_COLOR else MUTED_COLOR)
                    // 分頁保留選取文字提示，不再建立獨立色塊表面。
                    backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                    background = null
                    setOnClickListener {
                        documents[activeDocument] = sourceEditor.text.toString()
                        activeDocument = name
                        documentNameView.text = name
                        sourceEditor.setText(documents[name].orEmpty())
                        sourceEditor.setSelection(sourceEditor.text.length)
                        renderTabs()
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
            }
        }
        renderTabs()
        sourceEditor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                documents[activeDocument] = s?.toString().orEmpty()
            }
        })

        val tabScroll = HorizontalScrollView(activity).apply {
            contentDescription = "cpython.editor.document-tabs"
            isHorizontalScrollBarEnabled = false
            addView(tabRow, ViewGroup.LayoutParams(-2, -2))
        }
        val lineNumbers = TextView(activity).apply {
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

        // 文件分頁直接嵌入編輯器表面，不再佔用獨立的歷史檔案清單區域。
        val codeEditorSurface = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
            background = null
            addView(lineNumbers, LinearLayout.LayoutParams(dp(42), -1))
            addView(sourceEditor, LinearLayout.LayoutParams(0, -1, 1f))
        }
        val editorSurface = LinearLayout(activity).apply {
            contentDescription = "cpython.editor.surface"
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), 0, dp(2), dp(2))
            background = null
            addView(tabScroll, LinearLayout.LayoutParams(-1, dp(38)))
            addView(codeEditorSurface, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        // 新建檔案與開啟／儲存同屬附加操作，集中交由右側工具列呈現。
        val newDocumentButton = Button(activity).apply {
            text = "+"
            contentDescription = "cpython.editor.new-document"
            isAllCaps = false
            minWidth = dp(48)
            minHeight = dp(48)
            setTextColor(ACCENT_COLOR)
            background = null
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
                            documents.keys.any { it.equals(fileName, ignoreCase = true) } -> nameInput.error = "此檔案名稱已存在"
                            else -> {
                                documents[activeDocument] = sourceEditor.text.toString()
                                activeDocument = fileName
                                documents[activeDocument] = ""
                                documentNameView.text = activeDocument
                                sourceEditor.setText("")
                                sourceEditor.setSelection(0)
                                renderTabs()
                                dialog.dismiss()
                            }
                        }
                    }
                }
                dialog.show()
            }
        }
        // 檔案操作與新建入口集中放在附加功能區；文件分頁本身仍保留。
        val fileActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(newDocumentButton, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(iconButton(
                android.R.drawable.ic_menu_upload,
                "cpython.file.open",
                MUTED_COLOR
            ) { onOpenFileClick() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(iconButton(
                android.R.drawable.ic_menu_save,
                "cpython.file.save",
                MUTED_COLOR
            ) {
                documents[activeDocument] = sourceEditor.text.toString()
                onSaveFileClick()
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }

        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), 0, dp(2), 0)
            // 工作區透明並沿用 Activity 根背景；整頁只保留一張背景表面。
            background = null
            addView(editorSurface, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        return EditorWorkspaceViews(
            panel = panel,
            sourceEditor = sourceEditor,
            runButton = runButton,
            installWheelButton = installWheelButton,
            fileActions = fileActions,
            documentNameView = documentNameView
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
        setPadding(dp(16), dp(16), dp(16), dp(16))
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        val selectableBackground = android.util.TypedValue()
        if (activity.theme.resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless,
                selectableBackground,
                true
            )
        ) {
            setBackgroundResource(selectableBackground.resourceId)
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
        const val EDITOR_PREFERENCES = "editor_preferences"
        const val EDITOR_FONT_SIZE_SP = "font_size_sp"
        val KEYWORDS = Regex("\\b(def|class|return|if|elif|else|for|while|import|from|try|except|finally|with|as|pass|None|True|False|print)\\b")
        val ACCENT_COLOR = Color.rgb(105, 82, 119)
        val KEYWORD_COLOR = Color.rgb(105, 82, 119)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
    }
}
