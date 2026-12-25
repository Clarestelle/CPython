package org.clarestelle.cpython

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EditorDocumentSessionTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun createSession() = EditorDocumentSession(
        EditorProjectFileStore(temporaryFolder.root),
        "print('initial')"
    )

    @Test
    fun scratchDocumentsKeepIndependentContents() {
        val session = createSession()
        session.updateActiveContent("print('main')")
        val second = session.createScratchDocument()
        session.updateActiveContent("print('second')")

        assertEquals("print('second')", session.activeDocument().content)
        assertEquals("print('main')", session.select("scratch:main.py").content)
        assertEquals(second.key, session.documentKeys().last())
    }

    @Test
    fun projectDocumentCanBeCreatedSavedAndReopened() {
        val session = createSession()
        val created = session.createProjectFile("main.py")
        assertTrue(created.isProjectFile)
        assertFalse(created.isDirty)

        session.updateActiveContent("print('saved')\n")
        assertTrue(session.activeDocument().isDirty)
        val savedFile = session.saveActive(session.activeDocument().content)

        assertTrue(savedFile.isFile)
        assertTrue(savedFile.length() > 0L)
        assertFalse(session.activeDocument().isDirty)
        assertEquals("print('saved')\n", session.openProjectFile(savedFile).content)
    }

    @Test
    fun openingAnAlreadyOpenedProjectFileReusesItsDocument() {
        val session = createSession()
        val file = session.createProjectFile("shared.py")
        session.updateActiveContent("print('edited but not saved')")
        val reopened = session.openProjectFile(session.listProjectFiles().single())

        assertEquals(file.key, reopened.key)
        assertEquals("print('edited but not saved')", reopened.content)
        assertTrue(reopened.isDirty)
        assertEquals(2, session.documentKeys().size)
    }

    @Test
    fun temporaryDocumentCannotOverwriteProjectFiles() {
        val session = createSession()
        session.createScratchDocument()

        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            session.saveActive("print('not saved')")
        }
    }
}
