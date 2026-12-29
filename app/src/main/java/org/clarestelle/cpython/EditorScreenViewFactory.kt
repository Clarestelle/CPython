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

internal data class EditorScreenViews(
    val root: LinearLayout,
    val statusView: TextView,
    val sourceEditor: EditText,
    val runButton: ImageButton,
    val installWheelButton: Button,
    val executionOutputView: TextView,
    val documentNameView: TextView
)

/** 使用提供的 Editor 版型，保留既有設定、終端機與檔案操作入口。 */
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
        onOpenSettings: () -> Unit
    ): EditorScreenViews {
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(6))
            setBackgroundColor(T.CanvasPaper)
        }
        val editor = EditorWorkspaceViewFactory(activity).create(
            onRunClick = onRunClick,
            onInstallWheelClick = onInstallWheelClick,
            onSaveFileClick = onSaveFileClick,
            onOpenFileClick = onOpenFileClick,
            onCreateDocument = onCreateDocument,
            onDocumentExists = onDocumentExists,
            onInstallPackage = onInstallPackage
        )

        val primaryActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.editor.primary-actions"
        }
        primaryActions.addView(
            toolbarIcon(android.R.drawable.ic_menu_preferences, "cpython.open-settings", "設定", T.BrandAccent, T.BrandTint, 40, onOpenSettings),
            LinearLayout.LayoutParams(dp(40), dp(40))
        )
        editor.documentNameView.apply {
            contentDescription = "cpython.editor.active-document"
            setTextColor(T.BrandAccent)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), 0, dp(8), 0)
        }
        primaryActions.addView(editor.documentNameView, LinearLayout.LayoutParams(0, dp(40), 1f))
        editor.runButton.apply {
            contentDescription = "cpython.run"
            imageTintList = ColorStateList.valueOf(T.BrandAccent)
            background = T.rippleSurface(Color.TRANSPARENT, T.BrandTint, dp(T.RADIUS_CONTROL_DP))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        primaryActions.addView(editor.runButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        root.addView(primaryActions, LinearLayout.LayoutParams(-1, dp(44)))

        val statusView = TextView(activity).apply {
            text = activity.getString(R.string.runtime_initializing)
            contentDescription = "cpython.editor.status"
            textSize = 11.5f
            setTextColor(T.StatusReadyLight)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(8), 0)
        }
        val secondaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "cpython.editor.secondary-actions"
            addView(statusView, LinearLayout.LayoutParams(0, dp(36), 1f))
        }
        val toolsScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val toolGroup = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(editor.fileActions)
            editor.symbolToggleButton.apply {
                setImageResource(R.drawable.ic_keyboard_symbols)
                imageTintList = ColorStateList.valueOf(T.InkToolbar)
                background = T.rippleSurface(Color.TRANSPARENT, T.BrandTint, dp(T.RADIUS_CHIP_DP))
                minimumWidth = dp(36)
                minimumHeight = dp(36)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) tooltipText = "常用符號鍵盤"
            }
            addView(editor.symbolToggleButton, LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginStart = dp(4)
            })
            addView(
                toolbarIcon(android.R.drawable.ic_menu_view, "cpython.open-terminal", "終端機", T.InkToolbar, T.BrandTint, 36, onOpenTerminal),
                LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(4) }
            )
        }
        toolsScroll.addView(toolGroup)
        secondaryRow.addView(toolsScroll, LinearLayout.LayoutParams(-2, dp(36)))
        root.addView(secondaryRow, LinearLayout.LayoutParams(-1, dp(38)))

        root.addView(View(activity).apply { setBackgroundColor(T.Hairline) },
            LinearLayout.LayoutParams(-1, 1).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            })
        val editorFrame = FrameLayout(activity).apply {
            background = T.roundedSurface(T.SurfaceCard, T.Hairline, dp(T.RADIUS_CARD_DP), 1)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            addView(editor.panel, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(editorFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        val legacyOutput = TextView(activity).apply {
            contentDescription = "cpython.editor.output.legacy"
            visibility = View.GONE
        }
        return EditorScreenViews(root, statusView, editor.sourceEditor, editor.runButton,
            editor.installWheelButton, legacyOutput, editor.documentNameView)
    }

    private fun toolbarIcon(
        icon: Int, description: String, tooltip: String,
        tint: Int, ripple: Int, size: Int, action: () -> Unit
    ) = ImageButton(activity).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
        contentDescription = description
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) tooltipText = tooltip
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(8), dp(8), dp(8))
        minimumWidth = dp(size)
        minimumHeight = dp(size)
        background = T.rippleSurface(Color.TRANSPARENT, ripple, dp(T.RADIUS_CONTROL_DP))
        setOnClickListener { action() }
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
}
