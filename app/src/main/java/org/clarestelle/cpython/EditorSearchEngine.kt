package org.clarestelle.cpython

import java.util.regex.Matcher
import java.util.regex.Pattern

/** 純文字搜尋設定，不依賴 Android View 或 Python Runtime。 */
internal data class EditorSearchOptions(
    val matchCase: Boolean = false,
    val regex: Boolean = false,
    val wholeWord: Boolean = false
)

internal data class EditorSearchMatch(val start: Int, val end: Int)

internal data class EditorReplaceResult(val text: String, val replacements: Int)

/** 可獨立測試的 Editor 搜尋／取代引擎。 */
internal object EditorSearchEngine {
    fun compile(query: String, options: EditorSearchOptions = EditorSearchOptions()): Pattern {
        require(query.isNotEmpty()) { "Search query must not be empty." }
        val expression = if (options.regex) query else Pattern.quote(query)
        val wholeWordExpression = if (options.wholeWord) {
            "(?<![\\p{L}\\p{N}_])(?:$expression)(?![\\p{L}\\p{N}_])"
        } else {
            expression
        }
        val flags = if (options.matchCase) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        return Pattern.compile(wholeWordExpression, flags)
    }

    /** 從游標往後尋找，沒有後續結果時回到文件開頭。 */
    fun findNext(text: String, pattern: Pattern, startOffset: Int): EditorSearchMatch? {
        val offset = startOffset.coerceIn(0, text.length)
        val matcher = pattern.matcher(text)
        if (matcher.find(offset)) return EditorSearchMatch(matcher.start(), matcher.end())
        if (offset > 0) {
            matcher.reset()
            if (matcher.find() && matcher.start() < offset) {
                return EditorSearchMatch(matcher.start(), matcher.end())
            }
        }
        return null
    }

    /** 只取代目前完整選取且恰好符合搜尋規則的文字。 */
    fun replaceSelection(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        pattern: Pattern,
        replacement: String,
        regexReplacement: Boolean
    ): EditorReplaceResult? {
        if (selectionStart < 0 || selectionEnd <= selectionStart || selectionEnd > text.length) return null
        val matcher = pattern.matcher(text)
        val output = StringBuffer()
        var replaced = false
        while (matcher.find()) {
            if (matcher.start() == selectionStart && matcher.end() == selectionEnd) {
                val safeReplacement = if (regexReplacement) {
                    replacement
                } else {
                    Matcher.quoteReplacement(replacement)
                }
                matcher.appendReplacement(output, safeReplacement)
                replaced = true
                break
            }
            // 保留選取區之前的其他搜尋結果，不讓「取代」誤改第一個命中項。
            matcher.appendReplacement(output, Matcher.quoteReplacement(matcher.group()))
        }
        if (!replaced) return null
        matcher.appendTail(output)
        return EditorReplaceResult(output.toString(), replacements = 1)
    }

    /** 全部取代會計數，且一般文字模式下將 $ 與反斜線視為字面字元。 */
    fun replaceAll(
        text: String,
        pattern: Pattern,
        replacement: String,
        regexReplacement: Boolean
    ): EditorReplaceResult {
        val matcher = pattern.matcher(text)
        var count = 0
        while (matcher.find()) count++
        matcher.reset()
        val safeReplacement = if (regexReplacement) replacement else Matcher.quoteReplacement(replacement)
        return EditorReplaceResult(matcher.replaceAll(safeReplacement), count)
    }
}
