package org.clarestelle.cpython

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.widget.TextView
import org.clarestelle.cpython.terminal.TerminalScreenBuffer

/**
 * Android 顯示層：只負責把純 Kotlin TerminalScreenBuffer 快照轉成可選取文字與 ANSI 樣式。
 * PTY、命令輸入與 Session 生命週期仍由 Activity / TerminalSessionController 管理。
 */
internal class TerminalTextView(context: Context) : TextView(context) {
    private val screen = TerminalScreenBuffer(columns = 80, rows = 24)
    // ActivityStateStore 保存的是完整歷史；不可讓畫面模型的有限 scrollback 截斷已保存文字。
    private var preservedPrefix = ""

    init {
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
        isSaveEnabled = false
        setTextColor(Color.rgb(55, 47, 58))
        contentDescription = "cpython.terminal.output"
    }

    /** 已由增量 UTF-8 解碼器解出的文字統一從此入口進入 ANSI 畫面模型。 */
    fun appendTerminalText(value: CharSequence) {
        if (value.isEmpty()) return
        screen.append(value)
        renderSnapshot()
    }

    /** 還原或顯示一次性結果時重建畫面，避免直接改 TextView 導致模型與畫面脫節。 */
    fun replaceTerminalText(value: CharSequence) {
        // 大型還原內容保留為完整文字前綴；新 PTY 資料仍交給有限大小的 ANSI 畫面模型。
        preservedPrefix = value.toString()
        screen.clear()
        renderSnapshot()
    }

    fun clearTerminal() {
        preservedPrefix = ""
        screen.clear()
        renderSnapshot()
    }

    /** 將最後一筆 Python 執行耗時標成綠色，其他輸出樣式維持原狀。 */
    fun highlightLastElapsedDuration() {
        val current = text ?: return
        val value = current.toString()
        val start = value.lastIndexOf("耗時：")
        if (start < 0) return
        val end = value.indexOf('\n', start).let { if (it < 0) value.length else it }
        if (end <= start) return
        val styled = SpannableStringBuilder(current)
        styled.setSpan(
            ForegroundColorSpan(Color.rgb(115, 210, 160)),
            start,
            end,
            SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        text = styled
    }

    private fun renderSnapshot() {
        val snapshot = screen.snapshot()
        val output = SpannableStringBuilder()
        output.append(preservedPrefix)
        val rows = snapshot.scrollback + snapshot.cells
        var lastRow = snapshot.scrollback.size + snapshot.cursorRow
        for (index in rows.indices) {
            if (rows[index].any { !it.continuation && it.text != " " }) lastRow = maxOf(lastRow, index)
        }
        lastRow = lastRow.coerceIn(0, rows.lastIndex)

        for (rowIndex in 0..lastRow) {
            if (rowIndex > 0) output.append('\n')
            val row = rows[rowIndex]
            val isCursorRow = rowIndex == snapshot.scrollback.size + snapshot.cursorRow
            var lastColumn = row.indexOfLast { !it.continuation && it.text != " " }
            if (isCursorRow) lastColumn = maxOf(lastColumn, snapshot.cursorColumn)
            if (lastColumn < 0) continue

            for (column in 0..minOf(lastColumn, row.lastIndex)) {
                val cell = row[column]
                if (cell.continuation) continue
                val start = output.length
                output.append(cell.text)
                val end = output.length
                if (end <= start) continue

                var foreground = cell.foreground
                var background = cell.background
                if (cell.inverse) {
                    val swap = foreground
                    foreground = background
                    background = swap
                }
                foreground?.let { output.setSpan(
                    ForegroundColorSpan(decodeAnsiColor(it)), start, end,
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE
                ) }
                background?.let { output.setSpan(
                    BackgroundColorSpan(decodeAnsiColor(it)), start, end,
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE
                ) }
                if (cell.bold) output.setSpan(
                    StyleSpan(Typeface.BOLD), start, end,
                    SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        text = output
        contentDescription = "cpython.terminal.output"
        invalidate()
    }

    /**
     * ScreenBuffer 目前以 0..255 儲存 xterm 色盤索引、以 24-bit 整數儲存 RGB。
     * 低於 256 的 RGB 深色值目前無法與色盤索引區分，後續應由核心改成明確色彩型別。
     */
    private fun decodeAnsiColor(value: Int): Int {
        if (value > 255) {
            return Color.rgb((value shr 16) and 0xFF, (value shr 8) and 0xFF, value and 0xFF)
        }
        if (value < 16) return ANSI_BASE[value]
        if (value < 232) {
            val index = value - 16
            fun component(part: Int): Int = when (part) {
                0 -> 0
                1 -> 95
                else -> 55 + part * 40
            }
            return Color.rgb(component(index / 36), component((index / 6) % 6), component(index % 6))
        }
        val gray = 8 + (value - 232) * 10
        return Color.rgb(gray, gray, gray)
    }

    private companion object {
        val ANSI_BASE = intArrayOf(
            Color.BLACK, Color.rgb(170, 0, 0), Color.rgb(0, 170, 0),
            Color.rgb(170, 85, 0), Color.rgb(0, 0, 170), Color.rgb(170, 0, 170),
            Color.rgb(0, 170, 170), Color.rgb(170, 170, 170),
            Color.rgb(85, 85, 85), Color.rgb(255, 85, 85), Color.rgb(85, 255, 85),
            Color.rgb(255, 255, 85), Color.rgb(85, 85, 255), Color.rgb(255, 85, 255),
            Color.rgb(85, 255, 255), Color.WHITE
        )
    }
}
