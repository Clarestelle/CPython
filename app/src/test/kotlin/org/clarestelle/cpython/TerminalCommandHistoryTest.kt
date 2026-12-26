package org.clarestelle.cpython

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalCommandHistoryTest {
    @Test
    fun previousAndNextRestoreTheInputDraft() {
        val history = TerminalCommandHistory()
        history.record("pwd")
        history.record("ls")

        assertTrue(history.canNavigatePrevious)
        assertFalse(history.canNavigateNext)
        assertEquals("ls", history.previous("draft command"))
        assertEquals("pwd", history.previous("ls"))
        assertFalse(history.canNavigatePrevious)
        assertTrue(history.canNavigateNext)
        assertEquals("ls", history.next())
        assertEquals("draft command", history.next())
        assertFalse(history.canNavigateNext)
    }

    @Test
    fun consecutiveDuplicateCommandsAreStoredOnce() {
        val history = TerminalCommandHistory()
        history.record("ls")
        history.record("ls")
        history.record("pwd")
        history.record("ls")

        assertEquals(3, history.size)
    }

    @Test
    fun historyCapacityDropsOldestEntries() {
        val history = TerminalCommandHistory(maxEntries = 2)
        history.record("one")
        history.record("two")
        history.record("three")

        assertEquals(2, history.size)
        assertEquals("three", history.previous(""))
        assertEquals("two", history.previous("three"))
    }

    @Test
    fun blankCommandsAreNotStored() {
        val history = TerminalCommandHistory()
        history.record("   ")

        assertEquals(0, history.size)
        assertNull(history.previous(""))
        assertNull(history.next())
    }
}
