package org.clarestelle.cpython

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.widget.ImageButton
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

internal data class EditorScreenViews(
    val root: LinearLayout,
    val statusView: TextView,
    val sourceEditor: EditText,
    val runButton: ImageButton,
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
            // 減少外圍留白，把可用高度留給編輯器。
            setPadding(dp(8), 0, dp(8), dp(4))
            setBackgroundColor(Color.rgb(247, 244, 239))
        }
        val toolbar = android.widget.Toolbar(activity).apply {
            title = activity.getString(R.string.app_name)
            subtitle = "Python 3.15"
            setTitleTextColor(Color.rgb(55, 47, 58))
            setSubtitleTextColor(Color.rgb(132, 121, 132))
            setBackgroundColor(Color.rgb(247, 244, 239))
            contentInsetStartWithNavigation = 0
            // 設定固定放在左上角；右側只保留終端機入口。
            navigationContentDescription = "cpython.open-settings"
            setNavigationIcon(android.R.drawable.ic_menu_preferences)
            setNavigationOnClickListener { onOpenSettings() }
            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(toolbarIcon(
                    android.R.drawable.ic_menu_view,
                    "cpython.open-terminal",
                    "終端機",
                    onOpenTerminal
                ), LinearLayout.LayoutParams(dp(48), dp(48)))
            }
            addView(actions, android.widget.Toolbar.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, -2, Gravity.END
            ))
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(48)))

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
            topMargin = dp(2)
            bottomMargin = dp(3)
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

    private fun toolbarIcon(
        icon: Int,
        description: String,
        tooltip: String,
        action: () -> Unit
    ) = ImageButton(activity).apply {
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(Color.rgb(75, 67, 79))
        contentDescription = description
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            tooltipText = tooltip
        }
        scaleType = android.widget.ImageView.ScaleType.CENTER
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
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            setColor(fillColor)
            cornerRadius = radius.toFloat()
        }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()
}
