package org.clarestelle.cpython

/** UI 無關的 Shell 命令歷史；保留使用者在瀏覽歷史前輸入的草稿。 */
internal class TerminalCommandHistory(private val maxEntries: Int = 100) {
    private val entries = ArrayList<String>()
    private var position = 0
    private var draft = ""

    init {
        require(maxEntries > 0) { "Terminal history capacity must be positive." }
    }

    val size: Int
        get() = entries.size

    val canNavigatePrevious: Boolean
        get() = entries.isNotEmpty() && position > 0

    val canNavigateNext: Boolean
        get() = entries.isNotEmpty() && position < entries.size

    fun record(command: String) {
        if (command.isBlank()) return
        if (entries.lastOrNull() != command) entries.add(command)
        while (entries.size > maxEntries) entries.removeAt(0)
        position = entries.size
        draft = ""
    }

    fun previous(currentInput: String): String? {
        if (entries.isEmpty()) return null
        if (position == entries.size) draft = currentInput
        if (position > 0) position--
        return entries[position]
    }

    fun next(): String? {
        if (entries.isEmpty() || position >= entries.size) return null
        position++
        return if (position == entries.size) draft else entries[position]
    }
}
