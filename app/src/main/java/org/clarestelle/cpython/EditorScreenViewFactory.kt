package org.clarestelle.cpython

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

internal data class EditorScreenViews(
    val root: LinearLayout,
    val statusView: TextView,
    val sourceEditor: EditText,
    val runButton: Button,
    val installWheelButton: Button,
    val executionOutputView: TextView
)

/** 精簡的獨立編輯器畫面；終端機與進階工具不佔用編輯空間。 */
internal class EditorScreenViewFactory(private val activity: Activity) {
    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit,
        onSaveFileClick: () -> Unit,
        onOpenFileClick: () -> Unit,
        onInstallPackage: (String) -> Unit,
        onOpenTerminal: () -> Unit,
        onOpenSettings: () -> Unit
    ): EditorScreenViews {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(8))
            setBackgroundColor(Color.rgb(247, 244, 239))
        }
        val toolbar = android.widget.Toolbar(activity).apply {
            title = activity.getString(R.string.app_name)
            subtitle = "Python 3.15"
            setTitleTextColor(Color.rgb(55, 47, 58))
            setSubtitleTextColor(Color.rgb(132, 121, 132))
            setBackgroundColor(Color.rgb(247, 244, 239))
            contentInsetStartWithNavigation = 0
            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(Button(activity).apply {
                    text = "設定"
                    contentDescription = "cpython.open-settings"
                    isAllCaps = false
                    minHeight = dp(44)
                    setOnClickListener { onOpenSettings() }
                }, LinearLayout.LayoutParams(dp(76), -2))
                addView(Button(activity).apply {
                    text = "終端機"
                    contentDescription = "cpython.open-terminal"
                    isAllCaps = false
                    minHeight = dp(44)
                    setOnClickListener { onOpenTerminal() }
                }, LinearLayout.LayoutParams(dp(88), -2))
            }
            addView(actions, android.widget.Toolbar.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, -2, Gravity.END
            ))
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))

        val statusView = TextView(activity).apply {
            text = activity.getString(R.string.runtime_initializing)
            contentDescription = "cpython.editor.status"
            textSize = 12f
            setTextColor(Color.rgb(72, 99, 79))
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = roundedSurface(Color.rgb(239, 243, 237), dp(10))
        }
        root.addView(statusView, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4)
            bottomMargin = dp(6)
        })

        val editor = EditorWorkspaceViewFactory(activity).create(
            onRunClick = onRunClick,
            onInstallWheelClick = onInstallWheelClick,
            onSaveFileClick = onSaveFileClick,
            onOpenFileClick = onOpenFileClick,
            onInstallPackage = onInstallPackage
        )
        root.addView(editor.panel, LinearLayout.LayoutParams(-1, 0, 1f))

        // 保留舊 Activity 狀態介面相容性；輸出由 TerminalSessionCoordinator 統一持有。
        val legacyOutput = TextView(activity).apply {
            contentDescription = "cpython.editor.output.legacy"
            visibility = android.view.View.GONE
        }
        return EditorScreenViews(
            root = root,
            statusView = statusView,
            sourceEditor = editor.sourceEditor,
            runButton = editor.runButton,
            installWheelButton = editor.installWheelButton,
            executionOutputView = legacyOutput
        )
    }

    private fun roundedSurface(fillColor: Int, radius: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radius.toFloat()
        }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()
}
