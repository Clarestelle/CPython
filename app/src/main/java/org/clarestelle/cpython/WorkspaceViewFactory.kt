package org.clarestelle.cpython

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toolbar

/** Activity 與畫面分離：此類別只負責建立原生 Android 工作區元件。 */
internal data class WorkspaceViews(
    val root: View,
    val statusView: TextView,
    val sourceEditor: EditText,
    val runButton: ImageButton,
    val installWheelButton: Button,
    val outputView: TerminalTextView,
    val terminalCommandInput: EditText,
    val sendTerminalCommandButton: ImageButton
)

/** 使用 Android SDK 原生元件建立分層清楚的手機與大螢幕工作區。 */
internal class WorkspaceViewFactory(private val activity: Activity) {
    fun create(
        onRunClick: () -> Unit,
        onInstallWheelClick: () -> Unit,
        onTerminalCommand: (String) -> Boolean,
        onSaveFileClick: (String, String) -> Unit = { _, _ -> },
        onOpenFileClick: ((String, String) -> Unit) -> Unit = {},
        onCreateDocument: (String) -> Boolean = { false },
        onDocumentExists: (String) -> Boolean = { false },
        onInstallPackage: (String) -> Unit = {}
    ): WorkspaceViews {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND_COLOR)
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }

        // 保留原生 Toolbar，讓產品識別與版本資訊集中在頁面頂端。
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

        // 狀態獨立成一條輕量資訊列，不再與工作區內容混在一起。
        val statusView = TextView(activity).apply {
            text = activity.getString(R.string.runtime_initializing)
            textSize = 13f
            setTextColor(STATUS_COLOR)
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedSurface(STATUS_SURFACE_COLOR, STATUS_BORDER_COLOR, dp(12))
        }
        root.addView(statusView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(12)
        })

        // 所有裝置統一依方向切換：橫屏並列，豎屏使用工作區切換。
        val wideLayout = activity.resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val workspace = LinearLayout(activity).apply {
            orientation = if (wideLayout) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }

        // 編輯器 UI 由獨立 Factory 建立；編輯狀態與操作回呼維持原有契約。
        val editorViews = EditorWorkspaceViewFactory(activity).create(
            onRunClick = onRunClick,
            onInstallWheelClick = onInstallWheelClick,
            onSaveFileClick = onSaveFileClick,
            onOpenFileClick = onOpenFileClick,
            onCreateDocument = onCreateDocument,
            onDocumentExists = onDocumentExists,
            onInstallPackage = onInstallPackage
        )
        val editorSection = editorViews.panel
        val sourceEditor = editorViews.sourceEditor
        val runButton = editorViews.runButton
        val installWheelButton = editorViews.installWheelButton

        // 舊版共用工作區仍使用同一個 Application-scoped Terminal 狀態來源。
        // 日誌與畫面輸出分開清空，避免日誌操作意外抹除 Terminal 結果。
        val terminalCoordinator =
            (activity.application as? CpythonApplication)?.terminalSessionCoordinator
        // 終端機 UI 由獨立 Factory 建立；Activity 僅持有介面供生命週期協調。
        val terminalViews = TerminalWorkspaceViewFactory(activity).create(
            onTerminalCommand = onTerminalCommand,
            onClearOutput = { terminalCoordinator?.clearOutput() },
            onReadLog = { terminalCoordinator?.currentLog().orEmpty() },
            onClearLog = { terminalCoordinator?.clearLog() },
            onRunPython = onRunClick
        )
        val outputSection = terminalViews.panel
        val outputView = terminalViews.outputView
        val terminalCommandInput = terminalViews.terminalCommandInput
        val sendTerminalCommandButton = terminalViews.sendTerminalCommandButton
        // 豎屏使用獨立工作區切換；所有裝置橫屏皆保留並列操作。
        val editorWorkspaceButton = Button(activity).apply {
            text = "編輯器"
            contentDescription = "cpython.workspace.editor"
            isAllCaps = false
            minHeight = dp(44)
            backgroundTintList = ColorStateList.valueOf(ACCENT_COLOR)
            setTextColor(Color.WHITE)
        }
        val terminalWorkspaceButton = Button(activity).apply {
            text = "終端機"
            contentDescription = "cpython.workspace.terminal"
            isAllCaps = false
            minHeight = dp(44)
            backgroundTintList = ColorStateList.valueOf(ACCENT_SOFT_COLOR)
            setTextColor(ACCENT_COLOR)
        }
        val workspaceNavigation = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(editorWorkspaceButton, LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            addView(terminalWorkspaceButton, LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        }
        fun showWorkspace(showEditor: Boolean) {
            editorSection.visibility = if (showEditor) View.VISIBLE else View.GONE
            outputSection.visibility = if (showEditor) View.GONE else View.VISIBLE
            editorWorkspaceButton.backgroundTintList = ColorStateList.valueOf(
                if (showEditor) ACCENT_COLOR else ACCENT_SOFT_COLOR
            )
            editorWorkspaceButton.setTextColor(if (showEditor) Color.WHITE else ACCENT_COLOR)
            terminalWorkspaceButton.backgroundTintList = ColorStateList.valueOf(
                if (showEditor) ACCENT_SOFT_COLOR else ACCENT_COLOR
            )
            terminalWorkspaceButton.setTextColor(if (showEditor) ACCENT_COLOR else Color.WHITE)
        }
        editorWorkspaceButton.setOnClickListener { showWorkspace(true) }
        terminalWorkspaceButton.setOnClickListener { showWorkspace(false) }

        if (wideLayout) {
            workspaceNavigation.visibility = View.GONE
            workspace.addView(editorSection, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1.15f
            ).apply { marginEnd = dp(8) })
            workspace.addView(outputSection, LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 0.85f
            ).apply { marginStart = dp(8) })
        } else {
            showWorkspace(true)
            workspace.addView(editorSection, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            ))
            workspace.addView(outputSection, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            ))
            root.addView(workspaceNavigation, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }
        root.addView(workspace, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        return WorkspaceViews(
            root = root,
            statusView = statusView,
            sourceEditor = sourceEditor,
            runButton = runButton,
            installWheelButton = installWheelButton,
            outputView = outputView,
            terminalCommandInput = terminalCommandInput,
            sendTerminalCommandButton = sendTerminalCommandButton
        )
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
        // 延續既有暖色背景與紫色主色，不在這次改版更換品牌配色。
        val BACKGROUND_COLOR = Color.rgb(247, 244, 239)
        val ACCENT_COLOR = Color.rgb(105, 82, 119)
        val ACCENT_SOFT_COLOR = Color.rgb(239, 232, 243)
        val INK_COLOR = Color.rgb(55, 47, 58)
        val MUTED_COLOR = Color.rgb(132, 121, 132)
        val STATUS_COLOR = Color.rgb(72, 99, 79)
        val STATUS_SURFACE_COLOR = Color.rgb(239, 243, 237)
        val STATUS_BORDER_COLOR = Color.rgb(218, 228, 215)
        val PANEL_SURFACE_COLOR = Color.rgb(255, 253, 250)
        val INPUT_SURFACE_COLOR = Color.rgb(255, 255, 255)
        val PANEL_BORDER_COLOR = Color.rgb(230, 224, 217)
    }
}
