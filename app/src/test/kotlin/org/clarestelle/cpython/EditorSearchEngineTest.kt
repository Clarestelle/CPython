package org.clarestelle.cpython

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.regex.PatternSyntaxException

class EditorSearchEngineTest {
    @Test
    fun literalSearchIgnoresCaseAndWrapsFromEnd() {
        val pattern = EditorSearchEngine.compile("PRINT")
        val text = "print then Print"

        assertEquals(EditorSearchMatch(0, 5), EditorSearchEngine.findNext(text, pattern, 0))
        assertEquals(EditorSearchMatch(11, 16), EditorSearchEngine.findNext(text, pattern, 5))
        assertEquals(EditorSearchMatch(0, 5), EditorSearchEngine.findNext(text, pattern, text.length))
    }

    @Test
    fun wholeWordSearchDoesNotMatchInsideIdentifiers() {
        val pattern = EditorSearchEngine.compile(
            "cat",
            EditorSearchOptions(matchCase = true, wholeWord = true)
        )

        assertEquals(EditorSearchMatch(8, 11), EditorSearchEngine.findNext("scatter cat catfish", pattern, 0))
    }

    @Test
    fun literalReplaceTreatsDollarAndBackslashAsText() {
        val pattern = EditorSearchEngine.compile("x", EditorSearchOptions(matchCase = true))
        val result = EditorSearchEngine.replaceAll("x x", pattern, "$1\\path", regexReplacement = false)

        assertEquals("$1\\path $1\\path", result.text)
        assertEquals(2, result.replacements)
    }

    @Test
    fun regexReplaceSupportsCaptureGroups() {
        val pattern = EditorSearchEngine.compile("(foo)(bar)", EditorSearchOptions(regex = true, matchCase = true))
        val result = EditorSearchEngine.replaceAll("foobar", pattern, "$2$1", regexReplacement = true)

        assertEquals("barfoo", result.text)
        assertEquals(1, result.replacements)
    }

    @Test
    fun replaceSelectionRequiresTheEntireSelectionToMatch() {
        val pattern = EditorSearchEngine.compile("two", EditorSearchOptions(matchCase = true))
        val text = "one two"

        assertNull(
            EditorSearchEngine.replaceSelection(
                text, 4, 6, pattern, "2", regexReplacement = false
            )
        )
        val result = EditorSearchEngine.replaceSelection(
            text, 4, 7, pattern, "2", regexReplacement = false
        )
        assertEquals(EditorReplaceResult("one 2", 1), result)
    }

    @Test
    fun wholeWordReplaceRejectsPartOfAnIdentifier() {
        val pattern = EditorSearchEngine.compile(
            "cat",
            EditorSearchOptions(matchCase = true, wholeWord = true)
        )

        assertNull(
            EditorSearchEngine.replaceSelection(
                "catfish", 0, 3, pattern, "dog", regexReplacement = false
            )
        )
    }

    @Test
    fun invalidRegularExpressionIsRejected() {
        assertThrows(PatternSyntaxException::class.java) {
            EditorSearchEngine.compile("(", EditorSearchOptions(regex = true))
        }
    }
}
