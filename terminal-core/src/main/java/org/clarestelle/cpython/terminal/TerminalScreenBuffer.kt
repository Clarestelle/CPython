package org.clarestelle.cpython.terminal

/**
 * 純 Kotlin 終端畫面模型。只處理已解碼字元與 ANSI 控制序列，不依賴 Android View。
 * 同一實例必須由單一執行緒操作；UI 讀取不可變 Snapshot。
 */
class TerminalScreenBuffer(
    columns: Int = 80,
    rows: Int = 24,
    private val scrollbackLimit: Int = 1_000
) {
    data class Cell(
        val text: String = " ",
        val foreground: Int? = null,
        val background: Int? = null,
        val bold: Boolean = false,
        val inverse: Boolean = false,
        val continuation: Boolean = false
    )

    data class Snapshot(
        val columns: Int,
        val rows: Int,
        val cursorColumn: Int,
        val cursorRow: Int,
        val cursorVisible: Boolean,
        val cells: List<List<Cell>>,
        val scrollback: List<List<Cell>>
    ) {
        fun lineText(row: Int): String {
            require(row in cells.indices) { "Row is outside the terminal screen." }
            return cells[row].filterNot(Cell::continuation).joinToString("") { it.text }.trimEnd()
        }
    }

    private enum class State { TEXT, ESCAPE, CSI, OSC, OSC_ESCAPE }

    private var width = columns
    private var height = rows
    private var screen = newScreen(rows, columns)
    private val history = ArrayDeque<List<Cell>>()
    private var x = 0
    private var y = 0
    private var savedX = 0
    private var savedY = 0
    private var visible = true
    private var wrap = true
    private var wrapPending = false
    private var state = State.TEXT
    private val sequence = StringBuilder()
    private var fg: Int? = null
    private var bg: Int? = null
    private var isBold = false
    private var inverse = false

    init {
        require(columns > 0 && rows > 0) { "Terminal dimensions must be positive." }
        require(scrollbackLimit >= 0) { "Scrollback limit must not be negative." }
    }

    /** 控制序列可跨 append 呼叫，適用於任意 PTY 分塊。 */
    fun append(text: CharSequence) {
        var offset = 0
        while (offset < text.length) {
            val cp = Character.codePointAt(text, offset)
            offset += Character.charCount(cp)
            when (state) {
                State.TEXT -> consumeText(cp)
                State.ESCAPE -> consumeEscape(cp)
                State.CSI -> consumeCsi(cp)
                State.OSC -> if (cp == 7) state = State.TEXT else if (cp == 27) state = State.OSC_ESCAPE
                State.OSC_ESCAPE -> state = if (cp == '\\'.code) State.TEXT else State.OSC
            }
        }
    }

    fun resize(columns: Int, rows: Int) {
        require(columns > 0 && rows > 0) { "Terminal dimensions must be positive." }
        val replacement = newScreen(rows, columns)
        for (row in 0 until minOf(height, rows)) {
            for (column in 0 until minOf(width, columns)) {
                replacement[row][column] = screen[row][column]
            }
        }
        width = columns
        height = rows
        screen = replacement
        x = x.coerceIn(0, width - 1)
        y = y.coerceIn(0, height - 1)
        savedX = savedX.coerceIn(0, width - 1)
        savedY = savedY.coerceIn(0, height - 1)
        wrapPending = false
    }

    fun clear() {
        screen = newScreen(height, width)
        history.clear()
        x = 0
        y = 0
        savedX = 0
        savedY = 0
        wrapPending = false
        state = State.TEXT
        sequence.setLength(0)
        resetStyle()
    }

    fun snapshot() = Snapshot(
        width, height, x, y, visible,
        screen.map { it.toList() },
        history.toList()
    )

    private fun consumeText(cp: Int) {
        when (cp) {
            27 -> state = State.ESCAPE
            10 -> lineFeed()
            13 -> { x = 0; wrapPending = false }
            8 -> { x = (x - 1).coerceAtLeast(0); wrapPending = false }
            9 -> { x = (((x / 8) + 1) * 8).coerceAtMost(width - 1); wrapPending = false }
            in 0x20..0x10FFFF -> put(cp)
        }
    }

    private fun consumeEscape(cp: Int) {
        state = State.TEXT
        when (cp) {
            '['.code -> { sequence.setLength(0); state = State.CSI }
            ']'.code -> state = State.OSC
            '7'.code -> { savedX = x; savedY = y }
            '8'.code -> move(savedX, savedY)
            'D'.code -> lineFeed()
            'E'.code -> { x = 0; lineFeed() }
            'M'.code -> if (y == 0) scrollDown() else y--
            'c'.code -> clear()
        }
    }

    private fun consumeCsi(cp: Int) {
        if (cp in 0x40..0x7E) {
            executeCsi(cp.toChar(), sequence.toString())
            sequence.setLength(0)
            state = State.TEXT
        } else if (sequence.length < 128) {
            sequence.appendCodePoint(cp)
        } else {
            sequence.setLength(0)
            state = State.TEXT
        }
    }

    private fun executeCsi(command: Char, raw: String) {
        val privateMode = raw.startsWith("?")
        val values = raw.removePrefix("?").split(';').map { it.toIntOrNull() ?: 0 }
        fun arg(index: Int, default: Int = 1) =
            (values.getOrNull(index) ?: 0).let { if (it == 0) default else it }.coerceAtLeast(0)
        when (command) {
            'A' -> move(x, y - arg(0))
            'B' -> move(x, y + arg(0))
            'C' -> move(x + arg(0), y)
            'D' -> move(x - arg(0), y)
            'E' -> move(0, y + arg(0))
            'F' -> move(0, y - arg(0))
            'G', '`' -> move(arg(0) - 1, y)
            'd' -> move(x, arg(0) - 1)
            'H', 'f' -> move(arg(1) - 1, arg(0) - 1)
            'J' -> eraseDisplay(values.firstOrNull() ?: 0)
            'K' -> eraseLine(values.firstOrNull() ?: 0)
            'm' -> sgr(values)
            's' -> { savedX = x; savedY = y }
            'u' -> move(savedX, savedY)
            'h', 'l' -> {
                if (privateMode && values.contains(25)) visible = command == 'h'
                if (values.contains(7)) wrap = command == 'h'
            }
            'S' -> repeat(arg(0)) { scrollUp() }
            'T' -> repeat(arg(0)) { scrollDown() }
        }
    }

    private fun put(cp: Int) {
        val type = Character.getType(cp)
        val combining = type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
        if (combining) {
            val previousX = if (wrapPending) x else (x - 1).coerceAtLeast(0)
            val previous = screen[y][previousX]
            if (!previous.continuation) screen[y][previousX] = previous.copy(
                text = previous.text + String(Character.toChars(cp))
            )
            return
        }

        val cellWidth = displayWidth(cp)
        if (wrapPending) {
            if (wrap) { x = 0; lineFeed() }
            wrapPending = false
        }
        if (cellWidth == 2 && x == width - 1) {
            if (!wrap) return
            x = 0
            lineFeed()
        }
        screen[y][x] = cell(String(Character.toChars(cp)))
        if (cellWidth == 2) screen[y][x + 1] = cell("", continuation = true)
        if (x + cellWidth >= width) {
            x = width - 1
            wrapPending = true
        } else x += cellWidth
    }

    private fun cell(text: String, continuation: Boolean = false) =
        Cell(text, fg, bg, isBold, inverse, continuation)

    private fun lineFeed() {
        wrapPending = false
        if (y == height - 1) scrollUp() else y++
    }

    private fun scrollUp() {
        val removed = screen.removeAt(0).toList()
        if (scrollbackLimit > 0) {
            history.addLast(removed)
            while (history.size > scrollbackLimit) history.removeFirst()
        }
        screen.add(newRow(width))
        // 捲動畫面時游標留在原本的列位置；底列換行自然仍停在底列。
    }

    private fun scrollDown() {
        screen.removeAt(height - 1)
        screen.add(0, newRow(width))
    }

    private fun move(column: Int, row: Int) {
        x = column.coerceIn(0, width - 1)
        y = row.coerceIn(0, height - 1)
        wrapPending = false
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> {
                erase(y, x, width - 1)
                for (row in y + 1 until height) erase(row, 0, width - 1)
            }
            1 -> {
                for (row in 0 until y) erase(row, 0, width - 1)
                erase(y, 0, x)
            }
            2, 3 -> {
                for (row in 0 until height) erase(row, 0, width - 1)
                if (mode == 3) history.clear()
            }
        }
    }

    private fun eraseLine(mode: Int) {
        when (mode) {
            0 -> erase(y, x, width - 1)
            1 -> erase(y, 0, x)
            2 -> erase(y, 0, width - 1)
        }
    }

    private fun erase(row: Int, start: Int, end: Int) {
        if (row !in 0 until height || start > end) return
        val first = start.coerceAtLeast(0)
        val last = end.coerceAtMost(width - 1)
        if (first > last) return
        for (column in first..last) screen[row][column] = cell(" ")
    }

    private fun sgr(values: List<Int>) {
        if (values.isEmpty() || values.all { it == 0 }) { resetStyle(); return }
        var index = 0
        while (index < values.size) {
            val value = values[index]
            when (value) {
                0 -> resetStyle()
                1 -> isBold = true
                22 -> isBold = false
                7 -> inverse = true
                27 -> inverse = false
                39 -> fg = null
                49 -> bg = null
                in 30..37 -> fg = BASE[value - 30]
                in 40..47 -> bg = BASE[value - 40]
                in 90..97 -> fg = BRIGHT[value - 90]
                in 100..107 -> bg = BRIGHT[value - 100]
                38, 48 -> {
                    val foreground = value == 38
                    val color = when (values.getOrNull(index + 1)) {
                        5 -> values.getOrNull(index + 2)?.coerceIn(0, 255)?.also { index += 2 }
                        2 -> if (values.size > index + 4) {
                            val r = values[index + 2].coerceIn(0, 255)
                            val g = values[index + 3].coerceIn(0, 255)
                            val b = values[index + 4].coerceIn(0, 255)
                            index += 4
                            (r shl 16) or (g shl 8) or b
                        } else null
                        else -> null
                    }
                    if (foreground) fg = color else bg = color
                }
            }
            index++
        }
    }

    private fun resetStyle() { fg = null; bg = null; isBold = false; inverse = false }

    private fun newScreen(rows: Int, columns: Int) = MutableList(rows) { newRow(columns) }
    private fun newRow(columns: Int) = MutableList(columns) { Cell() }

    private fun displayWidth(cp: Int): Int {
        val type = Character.getType(cp)
        if (type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
        ) return 0
        return if (cp in 0x1100..0x115F || cp in 0x2E80..0xA4CF ||
            cp in 0xAC00..0xD7A3 || cp in 0xF900..0xFAFF ||
            cp in 0xFE10..0xFE6F || cp in 0xFF00..0xFF60 ||
            cp in 0x1F300..0x1FAFF || cp in 0x20000..0x3FFFF
        ) 2 else 1
    }

    private companion object {
        val BASE = listOf(0x000000, 0xAA0000, 0x00AA00, 0xAA5500, 0x0000AA, 0xAA00AA, 0x00AAAA, 0xAAAAAA)
        val BRIGHT = listOf(0x555555, 0xFF5555, 0x55FF55, 0xFFFF55, 0x5555FF, 0xFF55FF, 0x55FFFF, 0xFFFFFF)
    }
}

/** UTF-8 增量解碼器：保留讀取區塊末尾尚未完整的多位元組字元。 */
class Utf8StreamDecoder {
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
    private var pending = ByteArray(0)
    private var finished = false

    @Synchronized
    fun decode(bytes: ByteArray): String {
        check(!finished) { "UTF-8 decoder has already been finished." }
        val input = java.nio.ByteBuffer.allocate(pending.size + bytes.size)
            .put(pending).put(bytes).apply { flip() }
        val output = java.nio.CharBuffer.allocate(input.remaining() * 2 + 2)
        val result = decoder.decode(input, output, false)
        check(!result.isError) { "UTF-8 decode failed: $result" }
        pending = ByteArray(input.remaining())
        input.get(pending)
        output.flip()
        return output.toString()
    }

    @Synchronized
    fun finish(): String {
        if (finished) return ""
        val input = java.nio.ByteBuffer.wrap(pending)
        val output = java.nio.CharBuffer.allocate(pending.size * 2 + 2)
        val result = decoder.decode(input, output, true)
        check(!result.isError) { "UTF-8 final decode failed: $result" }
        val flushed = decoder.flush(output)
        check(!flushed.isError) { "UTF-8 decoder flush failed: $flushed" }
        pending = ByteArray(0)
        finished = true
        output.flip()
        return output.toString()
    }
}
