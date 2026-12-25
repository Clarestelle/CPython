package org.clarestelle.cpython

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal data class EditorScreenViews(
    val root: LinearLayout,
    val statusView: TextView,
    val sourceEditor: EditText,
    val runButton: Button,
    val installWheelButton: Button,
    val executionOutputView: TextView
)

/** Editor 的完整獨立頁面；不建立或持有 PTY、Shell 或 Terminal View。 */
internal class EditorScreenViewFactory(private val activity: Activity) {
    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit,
        onSaveFileClick: () -> Unit,
        onOpenFileClick: () -> Unit,
        onInstallPackage: (String) -> Unit,
        onOpenTerminal: () -> Unit
    ): EditorScreenViews {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
            setBackgroundColor(BACKGROUND_COLOR)
        }
        // 使用原生 Toolbar，並以單一動作進入另一個獨立 Activity。
        val toolbar = android.widget.Toolbar(activity).apply {
            title = activity.getString(R.string.app_name)
            subtitle = "Python 編輯器 · Official CPython 3.15"
            setTitleTextColor(INK_COLOR)
            setSubtitleTextColor(MUTED_COLOR)
            setBackgroundColor(BACKGROUND_COLOR)
            contentInsetStartWithNavigation = 0
            addView(Button(activity).apply {
                text = "終端機"
                contentDescription = "cpython.open-terminal"
                isAllCaps = false
                minHeight = dp(44)
                backgroundTintList = android.content.res.ColorStateList.valueOf(ACCENT_COLOR)
                setTextColor(Color.WHITE)
                setOnClickListener { onOpenTerminal() }
            }, android.widget.Toolbar.LayoutParams(
                dp(104), LinearLayout.LayoutParams.WRAP_CONTENT, Gravity.END
            ))
        }
        root.addView(toolbar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(56)
        ))

        val statusView = TextView(activity).apply {
            text = activity.getString(R.string.runtime_initializing)
            contentDescription = "cpython.editor.status"
            textSize = 13f
            setTextColor(STATUS_COLOR)
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedSurface(STATUS_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(12))
        }
        root.addView(statusView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6); bottomMargin = dp(8) })

        val editor = EditorWorkspaceViewFactory(activity).create(
            onRunClick = onRunClick,
            onInstallWheelClick = onInstallWheelClick,
            onSaveFileClick = onSaveFileClick,
            onOpenFileClick = onOpenFileClick,
            onInstallPackage = onInstallPackage
        )
        root.addView(editor.panel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.45f
        ))

        val outputPanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedSurface(PANEL_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(14))
        }
        outputPanel.addView(TextView(activity).apply {
            text = "Python 執行結果"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(INK_COLOR)
        }, wrapContent())
        val executionOutputView = TextView(activity).apply {
            contentDescription = "cpython.editor.output"
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextColor(INK_COLOR)
            setTextIsSelectable(true)
            text = activity.getString(R.string.output_placeholder)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val outputScroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            background = roundedSurface(OUTPUT_SURFACE_COLOR, PANEL_BORDER_COLOR, dp(9))
            addView(executionOutputView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        outputPanel.addView(outputScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = dp(6) })
        root.addView(outputPanel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.55f
        ).apply { topMargin = dp(8) })

        return EditorScreenViews(
            root = root,
            statusView = statusView,
            sourceEditor = editor.sourceEditor,
            runButton = editor.runButton,
            installWheelButton = editor.installWheelButton,
            executionOutputView = executionOutputView
        )
    }

    private fun roundedSurface(fillColor: Int, strokeColor: Int, radius: Int) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radius.toFloat()
            setStroke(dp(1), strokeColor)
        }

    private fun wrapContent() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private companion object {
        val BACKGROUND_COLOR = Color.rgb(247, 244, 239)
        val ACCENT_COLOR = Color.rgb(105, 82, 119)
        val INK_COLOR = Color.rgb(55, 47, 58)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
        val STATUS_COLOR = Color.rgb(72, 99, 79)
        val STATUS_SURFACE_COLOR = Color.rgb(239, 243, 237)
        val PANEL_SURFACE_COLOR = Color.rgb(255, 253, 250)
        val OUTPUT_SURFACE_COLOR = Color.rgb(250, 248, 245)
        val PANEL_BORDER_COLOR = Color.rgb(230, 224, 217)
    }
}
