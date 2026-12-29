package org.clarestelle.cpython.ui

import android.app.Activity
import android.content.res.Configuration
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.clarestelle.cpython.ui.CpythonDesignTokens as T
import org.clarestelle.cpython.ui.CpythonDesignTokens.dp

/**
 * 僅在平板橫屏（smallestScreenWidthDp >= 600 且 ORIENTATION_LANDSCAPE）啟用多欄版型；
 * 手機與平板豎屏完全沿用既有單欄畫面，不需修改。
 */
object TabletLandscapeLayout {

    fun isTabletLandscape(activity: Activity): Boolean {
        val config = activity.resources.configuration
        return config.smallestScreenWidthDp >= 600 &&
            config.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    /**
     * 寬幅編輯區：左 NavigationRail (64dp) + 可收合檔案側欄 (196dp) + 全高編輯區
     * 點擊執行後與手機版一致，直接跳轉至獨立 TerminalActivity 顯示輸出。
     */
    fun buildEditorWorkspace(
        activity: Activity,
        navRail: View,
        explorerPane: View,
        editorPane: View,
        useDark: Boolean
    ): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.FILL_VERTICAL
        val dividerColor = if (useDark) T.TerminalBorder else T.Hairline

        addView(navRail, LinearLayout.LayoutParams(activity.dp(64), -1))
        addView(verticalDivider(activity, dividerColor))
        addView(explorerPane, LinearLayout.LayoutParams(activity.dp(196), -1))
        addView(verticalDivider(activity, dividerColor))
        addView(editorPane, LinearLayout.LayoutParams(0, -1, 1f))
    }

    /**
     * 雙欄設定容器：左分類清單 (224dp) + 右側詳細選項面板
     */
    fun buildSettingsMasterDetail(
        activity: Activity,
        navRail: View,
        masterList: View,
        detailPane: View
    ): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(navRail, LinearLayout.LayoutParams(activity.dp(64), -1))
        addView(verticalDivider(activity, T.Hairline))
        addView(masterList, LinearLayout.LayoutParams(activity.dp(224), -1))
        addView(verticalDivider(activity, T.Hairline))
        addView(detailPane, LinearLayout.LayoutParams(0, -1, 1f))
    }

    private fun verticalDivider(activity: Activity, color: Int): View = View(activity).apply {
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(activity.dp(1), -1)
    }
}
