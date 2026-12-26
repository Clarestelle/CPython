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
            // 子按鈕限制在工具列範圍內，避免 Ripple／圖示向上下溢出。
            clipChildren = true
            clipToPadding = true
            orientation = LinearLayout.HORIZONTAL
            // 底部多留 4dp，使 24dp 工具按鈕整體上移約 2dp。
            setPadding(0, 0, 0, dp(4))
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
            // 次列按鈕由 32dp 容器垂直置中，避免 24dp 控件貼住上下邊界。
            clipChildren = true
            clipToPadding = true
            setBackgroundColor(Color.rgb(247, 244, 239))
            addView(primaryActions, LinearLayout.LayoutParams(-1, dp(48)))
            addView(toolbarActions, LinearLayout.LayoutParams(-1, dp(32)))
        }
        // 主列 48dp、次列 32dp；24dp 按鈕上下各留 4dp，並在列內垂直置中。
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(80)))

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
        // 次列按鈕與觸控範圍同為 24dp；左右統一留 8dp。
        toolbarActions.addView(editor.fileActions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(24)
        ))
        // 常用符號開關與檔案操作同列；面板內容仍屬編輯器，不會進入 Terminal。
        toolbarActions.addView(editor.symbolToggleButton, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            marginStart = dp(16)
        })
        toolbarActions.addView(toolbarIcon(
            android.R.drawable.ic_menu_view,
            "cpython.open-terminal",
            "終端機",
            action = onOpenTerminal
        ), LinearLayout.LayoutParams(dp(24), dp(24)).apply {
            // 恢復終端機按鈕與前一工具的 16dp 水平間距。
            marginStart = dp(16)
        })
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
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        // 次列圖示恢復 2dp 內距，避免圖示視覺尺寸過大。
        val buttonSize = if (primary) 48 else 24
        val contentPadding = if (primary) 14 else 2
        setPadding(dp(contentPadding), dp(contentPadding), dp(contentPadding), dp(contentPadding))
        minimumWidth = dp(buttonSize)
        minimumHeight = dp(buttonSize)
        val selectableBackground = android.util.TypedValue()
        if (activity.theme.resolveAttribute(
                if (primary) android.R.attr.selectableItemBackgroundBorderless
                else android.R.attr.selectableItemBackground,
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
