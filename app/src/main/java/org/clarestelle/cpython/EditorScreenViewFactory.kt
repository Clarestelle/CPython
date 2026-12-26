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
        // 附加工具與主操作收進同一列，回收第二列高度給程式碼編輯區。
        val toolbarActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.editor.secondary-actions"
        }
        // 主要操作獨立一列：設定與執行使用相同 48dp 觸控尺寸。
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
            // 設定固定在最左；檔案工具與終端機排在檔名右側，執行維持最右。
            addView(toolbarActions, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)
            ))
        }
        val toolbar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(247, 244, 239))
            addView(primaryActions, LinearLayout.LayoutParams(-1, dp(48)))
        }
        // 原本兩列共 96dp；合併後只保留 48dp，空間交還給編輯器。
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(48)))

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
        // 附加工具保持 48dp 觸控尺寸，緊接檔名排列，不侵入設定按鈕區域。
        toolbarActions.gravity = Gravity.CENTER_VERTICAL
        toolbarActions.addView(editor.fileActions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)
        ))
        toolbarActions.addView(toolbarIcon(
            android.R.drawable.ic_menu_view,
            "cpython.open-terminal",
            "終端機",
            action = onOpenTerminal
        ), LinearLayout.LayoutParams(dp(48), dp(48)))
        primaryActions.addView(editor.runButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            gravity = Gravity.END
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
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        setPadding(dp(if (primary) 14 else 16), dp(if (primary) 14 else 16),
            dp(if (primary) 14 else 16), dp(if (primary) 14 else 16))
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
