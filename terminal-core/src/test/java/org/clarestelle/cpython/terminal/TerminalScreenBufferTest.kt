package org.clarestelle.cpython.terminal

import org.junit.Assert.*
import org.junit.Test

class TerminalScreenBufferTest {
    @Test fun wrapsAndKeepsBoundedScrollback() {
        val screen = TerminalScreenBuffer(4, 2, 2)
        screen.append("abcdefghij")
        val snapshot = screen.snapshot()
        assertEquals("efgh", snapshot.lineText(0))
        assertEquals("ij", snapshot.lineText(1))
        assertEquals(1, snapshot.scrollback.size)
        assertEquals("abcd", snapshot.scrollback.single().filterNot { it.continuation }.joinToString("") { it.text }.trimEnd())
    }

    @Test fun carriageReturnOverwritesProgressLine() {
        val screen = TerminalScreenBuffer(24, 2)
        screen.append("progress 10%\rprogress 90%")
        assertEquals("progress 90%", screen.snapshot().lineText(0))
    }

    @Test fun csiSequenceCanBeSplitAcrossChunks() {
        val screen = TerminalScreenBuffer(10, 2)
        screen.append("abcdef")
        screen.append("\u001B[")
        screen.append("2D\u001B[K")
        assertEquals("abcd", screen.snapshot().lineText(0))
        assertEquals(4, screen.snapshot().cursorColumn)
    }

    @Test fun sgrStyleIsStoredOnCellsAndReset() {
        val screen = TerminalScreenBuffer(8, 2)
        screen.append("\u001B[1;31mX\u001B[0mY")
        val cells = screen.snapshot().cells[0]
        assertTrue(cells[0].bold)
        assertEquals(0xAA0000, cells[0].foreground)
        assertFalse(cells[1].bold)
        assertNull(cells[1].foreground)
    }

    @Test fun eraseDisplayClearsFromCursorAndPreservesCursor() {
        val screen = TerminalScreenBuffer(8, 2)
        screen.append("first\nsecond\u001B[1;1H\u001B[J")
        val snapshot = screen.snapshot()
        assertEquals("", snapshot.lineText(0))
        assertEquals("", snapshot.lineText(1))
        assertEquals(0, snapshot.cursorColumn)
        assertEquals(0, snapshot.cursorRow)
    }

    @Test fun wideAndCombiningCharactersUseExpectedCells() {
        val screen = TerminalScreenBuffer(8, 2)
        screen.append("A中文e\u0301")
        val cells = screen.snapshot().cells[0]
        assertEquals("A", cells[0].text)
        assertEquals("中", cells[1].text)
        assertTrue(cells[2].continuation)
        assertEquals("文", cells[3].text)
        assertTrue(cells[4].continuation)
        assertEquals("e\u0301", cells[5].text)
    }

    @Test fun resizePreservesVisibleContentAndClampsCursor() {
        val screen = TerminalScreenBuffer(8, 2)
        screen.append("hello")
        screen.resize(3, 1)
        val snapshot = screen.snapshot()
        assertEquals(3, snapshot.columns)
        assertEquals(1, snapshot.rows)
        assertEquals("hel", snapshot.lineText(0))
        assertEquals(2, snapshot.cursorColumn)
    }

    @Test fun utf8DecoderPreservesSplitMultibyteCharacters() {
        val decoder = Utf8StreamDecoder()
        val bytes = "A中文🙂Z".toByteArray(Charsets.UTF_8)
        val decoded = decoder.decode(bytes.copyOfRange(0, 2)) +
            decoder.decode(bytes.copyOfRange(2, 5)) +
            decoder.decode(bytes.copyOfRange(5, bytes.size)) +
            decoder.finish()
        assertEquals("A中文🙂Z", decoded)
    }

    @Test fun utf8DecoderReplacesIncompleteSequenceOnFinish() {
        val decoder = Utf8StreamDecoder()
        val bytes = "中".toByteArray(Charsets.UTF_8)
        assertEquals("", decoder.decode(bytes.copyOfRange(0, 1)))
        assertEquals("�", decoder.finish())
    }

    @Test fun rejectsInvalidDimensionsAndDoesNotMutateExistingScreen() {
        val screen = TerminalScreenBuffer(8, 2)
        screen.append("stable")
        assertTrue(runCatching { screen.resize(0, 24) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals("stable", screen.snapshot().lineText(0))
    }

    @Test fun cursorVisibilityCanBeControlled() {
        val screen = TerminalScreenBuffer(8, 2)
        screen.append("\u001B[?25l")
        assertFalse(screen.snapshot().cursorVisible)
        screen.append("\u001B[?25h")
        assertTrue(screen.snapshot().cursorVisible)
    }
}
