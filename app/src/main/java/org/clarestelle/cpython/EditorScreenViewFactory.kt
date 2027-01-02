package org.clarestelle.cpython

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import org.clarestelle.cpython.ui.CpythonDesignTokens as T
import org.clarestelle.cpython.ui.CpythonDesignTokens.dp

internal data class EditorScreenViews(
    val root: LinearLayout,
    val statusView: TextView,
    val sourceEditor: EditText,
    val runButton: ImageButton,
    val installWheelButton: Button,
    val executionOutputView: TextView,
    val documentNameView: TextView,
    val refreshPreferences: () -> Unit
)

/**
 * 基於原版 EditorScreenViewFactory.kt 進行直接升級：
 * 1. 保留原版緊湊雙列工具列心智模型（不新增底部導覽列，把垂直空間還給程式碼）。
 * 2. 修正原版所有工具圖示縮至 24dp 且 background=null 無觸控回饋的問題，改為 40dp 熱區 + Ripple。
 * 3. 修正原版建立 statusView 卻未 addView 掛載進畫面的問題，於次列左側即時呈現 Runtime 狀態。
 */
internal class EditorScreenViewFactory(private val activity: Activity) {

    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit,
        onSaveFileClick: (String, String) -> Unit,
        onOpenFileClick: ((String, String) -> Unit) -> Unit,
        onCreateDocument: (String) -> Boolean,
        onDocumentExists: (String) -> Boolean,
        onInstallPackage: (String) -> Unit,
        onOpenTerminal: () -> Unit,
        onOpenSettings: () -> Unit,
        initialDocumentName: String = "main.py"
    ): EditorScreenViews {
        val useDark = false
        val bgCanvas = if (useDark) T.TerminalCanvas else T.CanvasPaper
        val bgSurface = if (useDark) T.TerminalSurface else T.SurfaceCard
        val hairline = if (useDark) T.TerminalBorder else T.Hairline
        val ink = if (useDark) T.TerminalOutput else T.InkToolbar
        val statusColor = if (useDark) T.TerminalPrompt else T.StatusReadyLight
        val rippleColor = if (useDark) T.TerminalBorder else T.BrandTint

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(10), activity.dp(4), activity.dp(10), activity.dp(6))
            setBackgroundColor(bgCanvas)
        }

        val editor = EditorWorkspaceViewFactory(activity).create(
            onRunClick = onRunClick,
            onInstallWheelClick = onInstallWheelClick,
            onSaveFileClick = onSaveFileClick,
            onOpenFileClick = onOpenFileClick,
            onCreateDocument = onCreateDocument,
            onDocumentExists = onDocumentExists,
            onInstallPackage = onInstallPackage,
            initialDocumentName = initialDocumentName
        )

        // 第一列：設定（左）、目前檔名（中左，點擊切換文件）、執行鍵（右）
        val primaryActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.editor.primary-actions"
        }

        // 設定入口沿用原工具列尺寸、Ripple 與既有 onOpenSettings 導覽 callback。
        primaryActions.addView(
            toolbarIcon(
                android.R.drawable.ic_menu_preferences,
                "cpython.settings",
                "設定",
                if (useDark) T.TerminalPrompt else T.BrandAccent,
                rippleColor,
                onOpenSettings
            ),
            LinearLayout.LayoutParams(activity.dp(36), activity.dp(36)).apply {
                marginEnd = activity.dp(4)
            }
        )

        editor.documentNameView.apply {
            contentDescription = "cpython.editor.active-document"
            setTextColor(if (useDark) T.TerminalOutput else T.BrandAccent)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(activity.dp(6), 0, activity.dp(8), 0)
        }
        primaryActions.addView(
            editor.documentNameView,
            LinearLayout.LayoutParams(0, activity.dp(40), 1f)
        )

        editor.runButton.apply {
            contentDescription = "cpython.run"
            imageTintList = ColorStateList.valueOf(if (useDark) T.TerminalPrompt else T.BrandAccent)
            background = T.rippleSurface(Color.TRANSPARENT, rippleColor, activity.dp(T.RADIUS_CONTROL_DP))
            setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8))
        }
        primaryActions.addView(
            editor.runButton,
            LinearLayout.LayoutParams(activity.dp(40), activity.dp(40))
        )
        root.addView(primaryActions, LinearLayout.LayoutParams(-1, activity.dp(44)))

        // 修正原版未掛載 statusView 的缺漏：精簡顯示於次列左側，不額外吃掉編輯器高度
        val statusView = TextView(activity).apply {
            text = activity.getString(R.string.runtime_initializing)
            contentDescription = "cpython.editor.status"
            textSize = 11.5f
            setTextColor(statusColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(6), 0, activity.dp(8), 0)
        }

        val secondaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.editor.secondary-actions"
            addView(statusView, LinearLayout.LayoutParams(0, activity.dp(36), 1f))
        }

        val toolsScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
        }
        val toolGroup = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(editor.fileActions)
            addView(
                editor.symbolToggleButton.apply {
                    setImageResource(R.drawable.ic_keyboard_symbols)
                    imageTintList = ColorStateList.valueOf(ink)
                    background = T.rippleSurface(Color.TRANSPARENT, rippleColor, activity.dp(8))
                    minimumWidth = activity.dp(36)
                    minimumHeight = activity.dp(36)
                    setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8))
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        tooltipText = "常用符號鍵盤"
                    }
                },
                LinearLayout.LayoutParams(activity.dp(36), activity.dp(36)).apply {
                    marginStart = activity.dp(4)
                }
            )
            // 終端機入口放在第二列工具區末端，沿用工具列尺寸與 Ripple。
            addView(
                toolbarIcon(
                    android.R.drawable.ic_menu_view,
                    "cpython.terminal.open",
                    "終端機",
                    ink,
                    rippleColor,
                    onOpenTerminal
                ),
                LinearLayout.LayoutParams(activity.dp(36), activity.dp(36)).apply {
                    marginStart = activity.dp(4)
                }
            )
        }
        toolsScroll.addView(toolGroup)
        secondaryRow.addView(toolsScroll, LinearLayout.LayoutParams(-2, activity.dp(36)))
        root.addView(secondaryRow, LinearLayout.LayoutParams(-1, activity.dp(38)))

        // 細線分隔，避免厚重卡片層疊
        root.addView(
            View(activity).apply { setBackgroundColor(hairline) },
            LinearLayout.LayoutParams(-1, 1).apply {
                topMargin = activity.dp(2)
                bottomMargin = activity.dp(6)
            }
        )

        // 主編輯畫布（保留 EditorWorkspaceViewFactory 內的 42dp 行號欄與 24 個常用符號列）
        val editorFrame = FrameLayout(activity).apply {
            background = T.roundedSurface(bgSurface, hairline, activity.dp(T.RADIUS_CARD_DP), 1)
            setPadding(activity.dp(2), activity.dp(2), activity.dp(2), activity.dp(2))
            addView(editor.panel, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(editorFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        val legacyOutput = TextView(activity).apply {
            contentDescription = "cpython.editor.output.legacy"
            visibility = View.GONE
        }

        return EditorScreenViews(
            root = root,
            statusView = statusView,
            sourceEditor = editor.sourceEditor,
            runButton = editor.runButton,
            installWheelButton = editor.installWheelButton,
            executionOutputView = legacyOutput,
            documentNameView = editor.documentNameView,
            refreshPreferences = editor.refreshPreferences
        )
    }

    private fun toolbarIcon(
        icon: Int,
        description: String,
        tooltip: String,
        tint: Int,
        ripple: Int,
        action: () -> Unit
    ) = ImageButton(activity).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
        contentDescription = description
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            tooltipText = tooltip
        }
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8))
        minimumWidth = activity.dp(36)
        minimumHeight = activity.dp(36)
        background = T.rippleSurface(Color.TRANSPARENT, ripple, activity.dp(8))
        setOnClickListener { action() }
    }
}
