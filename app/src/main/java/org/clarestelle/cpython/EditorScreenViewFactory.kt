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
        val editor = EditorWorkspaceViewFactory(activity).create(
            onRunClick = onRunClick,
            onInstallWheelClick = onInstallWheelClick,
            onSaveFileClick = onSaveFileClick,
            onOpenFileClick = onOpenFileClick,
            onInstallPackage = onInstallPackage
        )
        // 第二列專放編輯工具，靠右排列，避免擠壓設定與檔名。
        val toolbarActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            contentDescription = "cpython.editor.secondary-actions"
        }
        // 第一列只保留設定與目前檔名，避免工具按鈕與設定區重疊。
        val primaryActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.editor.primary-actions"
            addView(toolbarIcon(
                android.R.drawable.ic_menu_preferences,
                "cpython.open-settings",
                "設定",
                primary = true,
                action = onOpenSettings
            ), LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(editor.documentNameView, LinearLayout.LayoutParams(0, dp(48), 1f))
            // 執行按鈕與設定同列，固定在上列最右側。
            addView(editor.runButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val toolbar = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(247, 244, 239))
            addView(primaryActions, LinearLayout.LayoutParams(-1, dp(48)))
            addView(toolbarActions, LinearLayout.LayoutParams(-1, dp(48)))
        }
        // 保留兩列 96dp 高度；工具列不再上移，編輯器使用其餘空間。
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(96)))

        val statusView = TextView(activity).apply {
            text = activity.getString(R.string.runtime_initializing)
            contentDescription = "cpython.editor.status"
            textSize = 12f
            setTextColor(Color.rgb(72, 99, 79))
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
            background = null
        }
        // 執行狀態列不再佔用編輯區高度；執行結果與耗時改由 Terminal 顯示。
        // 第二列工具保持 48dp 觸控尺寸並整組靠右，執行按鈕位於最右側。
        toolbarActions.addView(editor.fileActions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)
        ))
        toolbarActions.addView(toolbarIcon(
            android.R.drawable.ic_menu_view,
            "cpython.open-terminal",
            "終端機",
            action = onOpenTerminal
        ), LinearLayout.LayoutParams(dp(48), dp(48)))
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
        primary: Boolean = false,
        action: () -> Unit
    ) = ImageButton(activity).apply {
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(Color.rgb(75, 67, 79))
        contentDescription = description
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            tooltipText = tooltip
        }
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        // 只上移工具圖示本身 10dp；按鈕 48dp 觸控區仍留在下列，不侵入執行列。
        val contentLift = if (primary) 0 else 10
        setPadding(
            dp(if (primary) 14 else 16),
            dp(if (primary) 16 - contentLift else 14),
            dp(if (primary) 14 else 16),
            dp(if (primary) 16 + contentLift else 14)
        )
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
