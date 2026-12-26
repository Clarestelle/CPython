package org.clarestelle.cpython

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.widget.ImageButton
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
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
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            contentDescription = "cpython.editor.secondary-actions"
        }
        // 第一列只保留設定與目前檔名，避免工具按鈕與設定區重疊。
        val primaryActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.editor.primary-actions"
            // 48dp 位置槽保留版面；實際按鈕與觸控區縮為 24dp。
            addView(primaryActionSlot(toolbarIcon(
                android.R.drawable.ic_menu_preferences,
                "cpython.open-settings",
                "設定",
                action = onOpenSettings
            )), LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(editor.documentNameView, LinearLayout.LayoutParams(0, dp(48), 1f))
            // 執行按鈕與設定同列，固定在上列最右側。
            addView(primaryActionSlot(editor.runButton), LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val toolbar = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // 次列高度與工具按鈕同為 24dp，不額外佔用編輯器高度。
            clipChildren = true
            clipToPadding = true
            setBackgroundColor(Color.rgb(247, 244, 239))
            addView(primaryActions, LinearLayout.LayoutParams(-1, dp(48)))
            addView(toolbarActions, LinearLayout.LayoutParams(-1, dp(24)))
        }
        // 主列 48dp、次列 24dp；比原本 80dp 工具列少 8dp，空間交還編輯區。
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(72)))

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
        // 次列按鈕與觸控範圍同為 24dp；保留原有 16dp 工具間距。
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

    private fun primaryActionSlot(button: ImageButton) = FrameLayout(activity).apply {
        // 保留主列 48dp 佈局空間，但點擊只由置中的 24dp 按鈕接收。
        addView(button, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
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
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        // 主次列按鈕均以 24dp 本體作為實際觸控範圍。
        val buttonSize = 24
        val contentPadding = 2
        setPadding(dp(contentPadding), dp(contentPadding), dp(contentPadding), dp(contentPadding))
        minimumWidth = dp(buttonSize)
        minimumHeight = dp(buttonSize)
        // Ripple 使用 24dp 遮罩，按壓回饋不延伸到外層 48dp 位置槽。
        background = bounded24dpRipple()
        setOnClickListener { action() }
    }

    private fun bounded24dpRipple(): android.graphics.drawable.Drawable {
        val highlight = android.util.TypedValue()
        val highlightColor = if (activity.theme.resolveAttribute(
                android.R.attr.colorControlHighlight,
                highlight,
                true
            )
        ) {
            if (highlight.resourceId != 0) {
                activity.getColorStateList(highlight.resourceId)
            } else {
                android.content.res.ColorStateList.valueOf(highlight.data)
            }
        } else {
            android.content.res.ColorStateList.valueOf(Color.argb(48, 75, 67, 79))
        }
        // 遮罩尺寸跟隨按鈕本體；圓角只影響回饋外觀，不擴大觸控範圍。
        val mask = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            setColor(Color.WHITE)
            cornerRadius = dp(4).toFloat()
        }
        return android.graphics.drawable.RippleDrawable(highlightColor, null, mask)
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
