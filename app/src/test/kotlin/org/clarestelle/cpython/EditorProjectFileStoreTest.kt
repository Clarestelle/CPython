package org.clarestelle.cpython

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EditorProjectFileStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun createsWritesAndReadsProjectFile() {
        val store = EditorProjectFileStore(temporaryFolder.root)
        val file = store.createPythonFile("main.py")
        val source = "print('hello')\n"
        store.write(file, source)
        assertTrue(file.isFile)
        assertTrue(file.length() > 0L)
        assertEquals(source, store.read(file))
    }

    @Test
    fun rejectsDuplicateAndInvalidFileNames() {
        val store = EditorProjectFileStore(temporaryFolder.root)
        store.createPythonFile("main.py")
        assertThrows(IllegalStateException::class.java) { store.createPythonFile("main.py") }
        assertThrows(IllegalArgumentException::class.java) { store.createPythonFile("../outside.py") }
    }

    @Test
    fun enforcesTheConfiguredPythonIdentifierFilenamePattern() {
        val store = EditorProjectFileStore(temporaryFolder.root)

        assertTrue(store.createPythonFile("main.py").isFile)
        assertTrue(store.createPythonFile("_module2.py").isFile)
        assertTrue(store.createPythonFile("Main_3.py").isFile)

        assertThrows(IllegalArgumentException::class.java) { store.createPythonFile("3module.py") }
        assertThrows(IllegalArgumentException::class.java) { store.createPythonFile("module-name.py") }
        assertThrows(IllegalArgumentException::class.java) { store.createPythonFile("module.name.py") }
        assertThrows(IllegalArgumentException::class.java) { store.createPythonFile("module.PY") }
    }

    @Test
    fun listsOnlyDirectPythonFiles() {
        val store = EditorProjectFileStore(temporaryFolder.root)
        val root = File(temporaryFolder.root, "projects/default")
        store.createPythonFile("main.py")
        File(root, "notes.txt").writeText("not Python")
        val nested = File(root, "nested").apply { mkdirs() }
        File(nested, "hidden.py").writeText("print('hidden')")
        assertEquals(listOf("main.py"), store.listPythonFiles().map { it.name })
    }

    @Test
    fun acceptsAnExplicitSharedDirectoryWithoutChangingThePrivateDefault() {
        val privateStore = EditorProjectFileStore(temporaryFolder.root)
        val privateFile = privateStore.writeNamed("private.py", "print('private')\n")
        val shared = File(temporaryFolder.root, "shared/CPython")
        val store = EditorProjectFileStore(temporaryFolder.root, shared)
        val file = store.writeNamed("main.py", "print('shared')\n")
        assertEquals(shared.canonicalFile, file.canonicalFile.parentFile)
        assertTrue(file.isFile)
        assertTrue(file.length() > 0L)
        assertEquals("print('shared')\n", store.read(file))
        assertTrue(File(temporaryFolder.root, "projects/default").isDirectory)
        assertEquals("print('private')\n", privateStore.read(privateFile))
    }

    @Test
    fun rejectsFilesOutsideTheOwnedProjectDirectory() {
        val store = EditorProjectFileStore(temporaryFolder.root)
        val outside = File(temporaryFolder.root, "outside.py").apply { writeText("print('outside')") }
        assertThrows(IllegalArgumentException::class.java) { store.read(outside) }
        assertFalse(store.listPythonFiles().any { it.canonicalFile == outside.canonicalFile })
    }
}
