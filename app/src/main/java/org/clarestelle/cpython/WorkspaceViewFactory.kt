package org.clarestelle.cpython

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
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

/** Activity 與畫面分離：此類別只負責建立原生 Android 工作區元件。 */
internal data class WorkspaceViews(
    val root: View,
    val statusView: TextView,
    val sourceEditor: EditText,
    val runButton: Button,
    val installWheelButton: Button,
    val outputView: TextView
)

/** 使用 Android SDK 原生元件建立手機與大螢幕工作區。 */
internal class WorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit
    ): WorkspaceViews {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND_COLOR)
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }

        // 使用平台 Toolbar；標題與副標題遵循 Android App Bar 的呈現方式。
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

        val statusView = TextView(activity).apply {
            text = activity.getString(R.string.runtime_initializing)
            textSize = 14f
            setTextColor(STATUS_COLOR)
            maxLines = 2
            setPadding(dp(4), dp(8), dp(4), dp(12))
        }
        root.addView(statusView, wrapContent())

        val wideLayout = activity.resources.configuration.screenWidthDp >= 600
        val workspace = LinearLayout(activity).apply {
            orientation = if (wideLayout) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }

        val sourceEditor = EditText(activity).apply {
            // 大型程式碼仍由 ActivityStateStore 保存，避免 Bundle 重複保存。
            isSaveEnabled = false
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            textSize = 14f
            minLines = 6
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setText(activity.getString(R.string.python_sample))
            hint = activity.getString(R.string.code_editor_hint)
            isVerticalScrollBarEnabled = true
        }

        val runButton = Button(activity).apply {
            text = activity.getString(R.string.run_python)
            contentDescription = "cpython.run"
            isEnabled = false
            backgroundTintList = ColorStateList.valueOf(ACCENT_COLOR)
            setTextColor(Color.WHITE)
            setOnClickListener { onRunClick() }
        }
        val installWheelButton = Button(activity).apply {
            text = activity.getString(R.string.install_wheel)
            contentDescription = "cpython.install-wheel"
            isEnabled = false
            backgroundTintList = ColorStateList.valueOf(ACCENT_SOFT_COLOR)
            setTextColor(ACCENT_COLOR)
            setOnClickListener { onInstallWheelClick() }
        }

        val editorSection = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        editorSection.addView(sectionTitle("程式編輯器"), wrapContent())
        editorSection.addView(
            sourceEditor,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        actions.addView(runButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginEnd = dp(6) })
        actions.addView(installWheelButton, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        ).apply { marginStart = dp(6) })
        editorSection.addView(actions, wrapContent())

        val outputView = TextView(activity).apply {
            // 輸出區保留等寬字型與可選取文字的 Android 原生行為。
            isSaveEnabled = false
            typeface = Typeface.MONOSPACE
            textSize = 13f
            text = activity.getString(R.string.output_placeholder)
            setTextColor(INK_COLOR)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setTextIsSelectable(true)
        }
        val outputScroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            addView(outputView, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val outputSection = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        outputSection.addView(sectionTitle(activity.getString(R.string.output_title)), wrapContent())
        outputSection.addView(
            outputScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        if (wideLayout) {
            workspace.addView(editorSection, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1.1f
            ).apply { marginEnd = dp(12) })
            workspace.addView(outputSection, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 0.9f
            ).apply { marginStart = dp(12) })
        } else {
            editorSection.setPadding(0, 0, 0, dp(12))
            outputSection.setPadding(0, dp(12), 0, 0)
            workspace.addView(editorSection, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.1f
            ))
            workspace.addView(outputSection, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.9f
            ))
        }
        root.addView(workspace, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        return WorkspaceViews(
            root = root,
            statusView = statusView,
            sourceEditor = sourceEditor,
            runButton = runButton,
            installWheelButton = installWheelButton,
            outputView = outputView
        )
    }

    private fun sectionTitle(value: String) = TextView(activity).apply {
        text = value
        textSize = 18f
        setTextColor(INK_COLOR)
        setPadding(dp(4), dp(8), dp(4), dp(8))
    }

    private fun wrapContent() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private companion object {
        // 延續現有紫色與暖色背景；互動元件本身仍使用 Android 原生樣式。
        val BACKGROUND_COLOR = Color.rgb(247, 244, 239)
        val ACCENT_COLOR = Color.rgb(105, 82, 119)
        val ACCENT_SOFT_COLOR = Color.rgb(239, 232, 243)
        val INK_COLOR = Color.rgb(55, 47, 58)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
        val STATUS_COLOR = Color.rgb(72, 99, 79)
    }
}
