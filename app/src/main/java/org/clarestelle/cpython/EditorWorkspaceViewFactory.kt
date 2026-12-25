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
    val installWheelButton: Button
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
            minLines = 8
            setPadding(dp(10), dp(12), dp(10), dp(12))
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
            tint = Color.WHITE,
            action = onRunClick
        ).apply {
            isEnabled = false
            background = roundedSurface(ACCENT_COLOR, ACCENT_COLOR, dp(12))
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
                    minHeight = dp(40)
                    setTextColor(if (name == activeDocument) ACCENT_COLOR else MUTED_COLOR)
                    backgroundTintList = ColorStateList.valueOf(
                        if (name == activeDocument) TAB_ACTIVE else TAB_BACKGROUND
                    )
                    setOnClickListener {
                        documents[activeDocument] = sourceEditor.text.toString()
                        activeDocument = name
                        sourceEditor.setText(documents[name].orEmpty())
                        sourceEditor.setSelection(sourceEditor.text.length)
                        renderTabs()
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
            }
            tabRow.addView(Button(activity).apply {
                text = "+"
                contentDescription = "cpython.editor.new-document"
                isAllCaps = false
                minWidth = dp(44)
                minHeight = dp(40)
                setOnClickListener {
                    documents[activeDocument] = sourceEditor.text.toString()
                    var index = documents.size + 1
                    while (documents.containsKey("script$index.py")) index++
                    activeDocument = "script$index.py"
                    documents[activeDocument] = ""
                    sourceEditor.setText("")
                    renderTabs()
                }
            }, LinearLayout.LayoutParams(-2, -2))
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
            isHorizontalScrollBarEnabled = false
            addView(tabRow, ViewGroup.LayoutParams(-2, -2))
        }
        val lineNumbers = TextView(activity).apply {
            typeface = Typeface.MONOSPACE
            textSize = sourceEditor.textSize / activity.resources.displayMetrics.scaledDensity
            setTextColor(MUTED_COLOR)
            gravity = Gravity.TOP or Gravity.END
            setPadding(dp(8), dp(12), dp(8), dp(12))
            text = "1"
            background = roundedSurface(LINE_NUMBER_BACKGROUND, PANEL_BORDER_COLOR, dp(8))
        }
        sourceEditor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val count = (s?.count { it == '\n' } ?: 0) + 1
                lineNumbers.text = (1..count).joinToString("\n")
            }
        })

        val editorSurface = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = roundedSurface(EDITOR_BACKGROUND, PANEL_BORDER_COLOR, dp(12))
            addView(lineNumbers, LinearLayout.LayoutParams(dp(42), -1))
            addView(sourceEditor, LinearLayout.LayoutParams(0, -1, 1f))
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply {
                text = "SOURCE"
                textSize = 11f
                letterSpacing = 0.08f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(MUTED_COLOR)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(activity).apply {
                text = "Python"
                textSize = 11f
                setTextColor(MUTED_COLOR)
            })
        }

        // 檔案操作位於編輯器上方；執行操作留在編輯器下方，符合工作順序。
        val fileActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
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
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
        }

        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = roundedSurface(PANEL_BACKGROUND, PANEL_BORDER_COLOR, dp(14))
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(tabScroll, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            })
            addView(fileActions, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            })
            addView(editorSurface, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(runButton, LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                gravity = Gravity.END
                topMargin = dp(8)
            })
        }

        return EditorWorkspaceViews(
            panel = panel,
            sourceEditor = sourceEditor,
            runButton = runButton,
            installWheelButton = installWheelButton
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
        scaleType = android.widget.ImageView.ScaleType.CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))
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
        const val EDITOR_PREFERENCES = "editor_preferences"
        const val EDITOR_FONT_SIZE_SP = "font_size_sp"
        val KEYWORDS = Regex("\\b(def|class|return|if|elif|else|for|while|import|from|try|except|finally|with|as|pass|None|True|False|print)\\b")
        val PANEL_BACKGROUND = Color.rgb(255, 253, 250)
        val EDITOR_BACKGROUND = Color.rgb(255, 255, 255)
        val LINE_NUMBER_BACKGROUND = Color.rgb(248, 246, 242)
        val TAB_ACTIVE = Color.rgb(239, 232, 243)
        val TAB_BACKGROUND = Color.rgb(246, 243, 239)
        val PANEL_BORDER_COLOR = Color.rgb(230, 224, 217)
        val ACCENT_COLOR = Color.rgb(105, 82, 119)
        val KEYWORD_COLOR = Color.rgb(105, 82, 119)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
    }
}
