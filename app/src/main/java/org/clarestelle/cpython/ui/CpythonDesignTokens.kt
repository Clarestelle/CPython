package org.clarestelle.cpython.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable

/**
 * CPython Android 升級版設計 Token。
 * 直接承襲並集中原 repo 散落於 ViewFactory / Activity 的實際色碼：
 * - 暖紙底色 #F7F4EF（EditorScreen / SettingsActivity）
 * - 暮紫強調 #695277（EditorWorkspace ACCENT_COLOR）
 * - 啟動深李 #30283B（colors.xml ic_launcher_background）
 * - 符號列底 #EFEBE6（EditorWorkspace symbolPanel）
 * - 終端深岩 #141B24、翠綠提示 #73D2A0（TerminalActivity / TerminalWorkspace）
 */
internal object CpythonDesignTokens {

    // 與原版 SettingsActivity / EditorWorkspace 完全一致的偏好設定鍵名與範圍
    const val EDITOR_PREFERENCES = "editor_preferences"
    const val EDITOR_FONT_SIZE_SP = "font_size_sp"
    const val EDITOR_SHOW_LINE_NUMBERS = "show_line_numbers"
    const val EDITOR_SYNTAX_HIGHLIGHT = "syntax_highlight"
    const val EDITOR_AUTO_INDENT = "auto_indent"
    const val EDITOR_TAB_WIDTH = "tab_width"
    const val EDITOR_AUTO_PAIR_CURSOR = "auto_pair_cursor"
    const val EDITOR_SHOW_SYMBOLS_DEFAULT = "show_symbols_default"
    const val MIN_EDITOR_FONT_SP = 10f
    const val MAX_EDITOR_FONT_SP = 32f
    const val DEFAULT_EDITOR_FONT_SP = 14f

    // 終端機、套件與診斷延伸設定鍵名（不影響既有鍵值相容性）
    const val TERMINAL_FONT_SIZE_SP = "terminal_font_size_sp"
    const val TERMINAL_HISTORY_LIMIT = "command_history_limit"
    const val RUN_AUTO_OPEN_TERMINAL = "auto_open_terminal_on_run"
    const val ENV_PYTHON_UTF8 = "env_python_utf8"
    const val ENV_DONT_WRITE_BYTECODE = "env_dont_write_bytecode"
    const val PYPI_INDEX_URL = "pypi_index_url"
    const val PYPI_TIMEOUT_SECONDS = "pypi_timeout_seconds"
    const val PYPI_STRICT_ABI = "pypi_strict_abi_verify"
    const val WORKSPACE_STORAGE_MODE = "workspace_storage_mode"
    const val WORKSPACE_RESTORE_LAST = "workspace_restore_last_doc"
    const val DIAGNOSTICS_MIN_LEVEL = "diagnostics_min_level"

    // 暖紙淺色系（Editor / Settings）
    val CanvasPaper = Color.parseColor("#F7F4EF")
    val SurfaceCard = Color.parseColor("#FFFFFF")
    val SymbolBarSurface = Color.parseColor("#EFEBE6")
    val SettingsStatusBg = Color.parseColor("#FFFDFA")
    val Hairline = Color.parseColor("#E4DED5")
    val InkPrimary = Color.parseColor("#372F3A")
    val InkToolbar = Color.parseColor("#4B434F")
    val InkMuted = Color.parseColor("#847984")
    val StatusReadyLight = Color.parseColor("#48634F")

    // 主強調色（預設沿用原版暮紫 #695277，亦可設為圖示深李 #30283B）
    val BrandAccent = Color.parseColor("#695277")
    val LauncherPlum = Color.parseColor("#30283B")
    val BrandTint = Color.parseColor("#EEEAF3")

    // 終端深岩系（承襲 TerminalActivity / TerminalWorkspace 實際色碼）
    val TerminalCanvas = Color.parseColor("#141B24")
    val TerminalInk = Color.parseColor("#DCE6F0")
    val TerminalSurface = Color.parseColor("#1C2633")
    val TerminalBorder = Color.parseColor("#2B384A")
    val TerminalOutput = Color.parseColor("#DCE6F0")
    val TerminalMuted = Color.parseColor("#91A1B3")
    val TerminalPrompt = Color.parseColor("#73D2A0")
    val TerminalWarn = Color.parseColor("#E7C46A")
    val TerminalError = Color.parseColor("#F27878")

    // 完整 Python 語法高亮色（取代原版單色關鍵字正則）
    val SyntaxKeyword = Color.parseColor("#695277")
    val SyntaxString = Color.parseColor("#0F766E")
    val SyntaxBuiltin = Color.parseColor("#0369A1")
    val SyntaxNumber = Color.parseColor("#B45309")
    val SyntaxComment = Color.parseColor("#847984")

    const val RADIUS_CARD_DP = 14
    const val RADIUS_CONTROL_DP = 10
    const val RADIUS_CHIP_DP = 8

    fun Context.dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    fun roundedSurface(
        fillColor: Int,
        strokeColor: Int? = null,
        radiusPx: Int,
        strokePx: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx.toFloat()
        setColor(fillColor)
        if (strokeColor != null && strokePx > 0) {
            setStroke(strokePx, strokeColor)
        }
    }

    fun rippleSurface(
        fillColor: Int,
        rippleColor: Int,
        radiusPx: Int,
        strokeColor: Int? = null,
        strokePx: Int = 1
    ): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(rippleColor),
        roundedSurface(fillColor, strokeColor, radiusPx, strokePx),
        roundedSurface(Color.WHITE, null, radiusPx, 0)
    )
}
